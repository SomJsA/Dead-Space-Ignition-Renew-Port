namespace Hleig.Navigation {
    using System;
    using System.Collections.Generic;
    using System.Drawing;
    using System.Drawing.Drawing2D;
    using System.IO;
    using System.Windows.Forms;

    public sealed class CampaignCanvas : Control {
        private sealed class Chapter {
            public string Id;
            public RectangleF Bounds;
            public RectangleF DetailBounds;
            public readonly Dictionary<string, RectangleF> DetailNodes = new Dictionary<string, RectangleF>();
        }

        private sealed class Checkpoint {
            public string Id;
            public RectangleF Bounds;
            public readonly List<string> Next = new List<string>();
            public readonly List<Card> Cards = new List<Card>();
        }

        private sealed class Card {
            public Checkpoint Node;
            public string Kind, Label;
            public int Number;
            public RectangleF Bounds;
            public Image Preview;
        }

        private readonly Color surface = Color.FromArgb(10, 23, 30);
        private readonly Color cardBack = Color.FromArgb(20, 38, 47);
        private readonly Color text = Color.FromArgb(232, 239, 246);
        private readonly Color muted = Color.FromArgb(166, 190, 208);
        private readonly Color selectedColor = Color.FromArgb(122, 228, 211);
        private readonly Dictionary<string, Chapter> chapters = new Dictionary<string, Chapter>();
        private readonly Dictionary<string, Checkpoint> nodes = new Dictionary<string, Checkpoint>();
        private readonly Dictionary<string, Image> puzzleIcons = new Dictionary<string, Image>();
        private readonly List<Card> cards = new List<Card>();
        private HashSet<string> seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        private readonly Font label = new Font("Segoe UI", 13, FontStyle.Regular, GraphicsUnit.Pixel);
        private readonly Font strong = new Font("Segoe UI", 15, FontStyle.Bold, GraphicsUnit.Pixel);
        private readonly Font overview = new Font("Segoe UI", 13, FontStyle.Bold, GraphicsUnit.Pixel);
        private RectangleF world;
        private Size cardSize;
        private int cardGap;
        private PointF origin;
        private float zoom = 1;
        private RectangleF fitBounds;
        private bool fitReadable;
        private Point pressed, last;
        private bool isPressing, dragged;
        private MouseButtons heldButton;
        private Card selected;
        private Chapter detail;

        public event EventHandler SelectionChanged;
        public event EventHandler ZoomChanged;
        public string ZoomText { get { return Math.Round(zoom * 100) + "%"; } }
        public string SelectedNode { get { return selected == null ? null : selected.Node.Id; } }
        public string SelectedEvent { get { return selected == null || selected.Kind == "story" ? null : selected.Label; } }
        public bool SelectedAvailable { get { return selected != null && IsAvailable(selected); } }
        public string SelectionRestriction {
            get {
                if (selected == null || IsAvailable(selected)) return "";
                if (selected.Kind == "choice") return T("Reach this story choice in the campaign to unlock it.", "在战役中看到此选项后解锁。");
                if (selected.Kind == "film") return T("Watch this cutscene in the campaign to unlock it.", "在战役中看完此影片后解锁。");
                return T("Reach this minigame in the campaign to unlock it.", "在战役中进入此小游戏后解锁。");
            }
        }
        public string SelectedCaption {
            get {
                if (selected == null) return T("Select a cutscene, story choice, or minigame", "选择影片、分支或小游戏");
                if (selected.Kind == "choice") return T("Story choice · Checkpoint ", "剧情选择 · 节点 ") + selected.Node.Id;
                string number = selected.Number > 0 ? selected.Number.ToString("00") + "  " : "";
                string title = number + KindName(selected.Kind);
                return title + T("    ·    Checkpoint ", "    ·    节点 ") + selected.Node.Id;
            }
        }

        public void SetStoryHistory(string[] events) {
            var next = new HashSet<string>(events ?? new string[0], StringComparer.OrdinalIgnoreCase);
            if (seen.SetEquals(next)) return;
            seen = next;
            NotifySelection();
        }
        private bool IsAvailable(Card card) { return seen.Contains(card.Label); }

        public CampaignCanvas() {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint |
                ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
            TabStop = true;
            BackColor = surface;
            Text = T("Story canvas", "剧情树");
            AccessibleName = T("Story canvas", "剧情树");
            AccessibleDescription = T("Drag to pan and scroll to zoom. Use the arrow keys to pan, Tab for the toolbar, and brackets to browse cards.", "拖动或按方向键平移，滚轮缩放。Tab 切换工具，左右方括号浏览卡片。");
        }

        public void SetDocument(int width, int height, int cardWidth, int cardHeight, int gap) {
            world = new RectangleF(0, 0, width, height);
            cardSize = new Size(cardWidth, cardHeight);
            cardGap = gap;
            FitAll();
        }

        public void AddChapter(string id, int x, int y, int w, int h) {
            chapters.Add(id, new Chapter { Id = id, Bounds = new RectangleF(x, y, w, h) });
        }

        public void SetChapterDetail(string id, int x, int y, int w, int h) {
            chapters[id].DetailBounds = new RectangleF(x, y, w, h);
        }

        public void AddDetailCheckpoint(string chapter, string id, int x, int y, int w, int h) {
            chapters[chapter].DetailNodes.Add(id, new RectangleF(x, y, w, h));
        }

        public void AddCheckpoint(string id, int x, int y, int w, int h) {
            nodes.Add(id, new Checkpoint { Id = id, Bounds = new RectangleF(x, y, w, h) });
        }

        public void AddLink(string from, string to) { nodes[from].Next.Add(to); }

        public void LoadPuzzleIcon(string kind, string path) {
            if (!File.Exists(path)) return;
            using (Image image = Image.FromFile(path)) puzzleIcons.Add(kind, new Bitmap(image));
        }

        public void AddCard(string id, string kind, string name, int number, string preview) {
            Checkpoint node = nodes[id];
            RectangleF box = node.Bounds;
            var card = new Card {
                Node = node, Kind = kind, Label = name, Number = number,
                Bounds = new RectangleF(box.Left + 9 + node.Cards.Count * (cardSize.Width + cardGap),
                    box.Top + 30, cardSize.Width, cardSize.Height)
            };
            if (!String.IsNullOrEmpty(preview) && File.Exists(preview)) {
                using (Image image = Image.FromFile(preview)) card.Preview = new Bitmap(image);
            }
            cards.Add(card);
            node.Cards.Add(card);
        }

        // Visual navigation never launches a checkpoint or picks a story choice.
        public string ActiveRoute { get { return detail == null ? "" : detail.Id; } }
        public bool HasRoute(string id) { return chapters.ContainsKey(id); }
        private static string T(string en,string zh) { return StoryLanguage.Pick(en,zh); }
        private static string Quantity(int n,string singular,string plural,string unit) {
            return StoryLanguage.Chinese ? n+" "+unit : n+" "+(n==1?singular:plural);
        }

        public string RouteSummary(bool compact) {
            int total=0,films=0,games=0,decisions=0;
            foreach(Checkpoint item in nodes.Values) {
                if (detail!=null && !detail.DetailNodes.ContainsKey(item.Id)) continue;
                total++;
                foreach(Card card in item.Cards) {
                    if(card.Kind=="film") films++;
                    else if(card.Kind=="choice") decisions++;
                    else if(card.Kind!="story") games++;
                }
            }
            if (compact) return Quantity(total,"checkpoint","checkpoints","个节点");
            string label=Quantity(total,"checkpoint","checkpoints","个节点")+"   ·   "+
                Quantity(films,"film","films","段影片")+"   ·   "+Quantity(games,"game","games","个小游戏");
            if(decisions>0) label+="   ·   "+Quantity(decisions,"choice","choices","处分支");
            return label;
        }

        // Use the supplied detailed maps where present. For linear routes, keep the
        // source checkpoint order and split between checkpoints, never within a card set.
        public void PrepareRoutes() {
            foreach (Chapter chapter in chapters.Values) {
                if(!chapter.DetailBounds.IsEmpty) continue;
                var route=new List<Checkpoint>();
                foreach(Checkpoint node in nodes.Values)
                    if(chapter.Bounds.Contains(node.Bounds)) route.Add(node);
                if (route.Count==0) continue;
                route.Sort(delegate(Checkpoint a,Checkpoint b){return a.Bounds.Left.CompareTo(b.Bounds.Left);});
                const float margin=30f, gap=24f, top=63f;
                float total=0,high=0;
                foreach(Checkpoint item in route){total+=item.Bounds.Width+gap;high=Math.Max(high,item.Bounds.Height);}
                float best=total, partial=0;
                int rowBreak=route.Count;
                for(int i=1;i<route.Count;i++){
                    partial+=route[i-1].Bounds.Width+gap;
                    float longer=Math.Max(partial,total-partial);
                    if(longer<best){best=longer;rowBreak=i;}
                }
                float x=margin,y=top;
                for(int i=0;i<route.Count;i++){
                    if(i==rowBreak){x=margin;y+=high+gap;}
                    var node=route[i];
                    chapter.DetailNodes.Add(node.Id,new RectangleF(x,y,node.Bounds.Width,node.Bounds.Height));
                    x+=node.Bounds.Width+gap;
                }
                chapter.DetailBounds=new RectangleF(0,0,best-gap+2*margin,y+high+margin);
            }
        }

        public void FitAll() { ShowView(null, world); }
        public void ClearSelection() { Select(null); }

        public void ShowChapterGroup(char number) {
            if(chapters.ContainsKey(number.ToString())) ShowChapter(number.ToString());
            else if(chapters.ContainsKey(number+"A")) ShowChapter(number+"A");
        }


        public void ShowChapter(string id) {
            Chapter chapter = chapters[id];
            if (!chapter.DetailBounds.IsEmpty) ShowView(chapter, chapter.DetailBounds);
            else ShowView(null, chapter.Bounds, true);
        }

        private void ShowView(Chapter chapter, RectangleF bounds, bool readable = false) {
            detail = chapter;
            ClearSelection();
            Fit(bounds, readable);
        }

        private RectangleF NodeBounds(Checkpoint node) {
            if (detail == null) return node.Bounds;
            RectangleF bounds;
            return detail.DetailNodes.TryGetValue(node.Id, out bounds) ? bounds : RectangleF.Empty;
        }

        private RectangleF CardBounds(Card card) {
            var node = NodeBounds(card.Node);
            if (node.IsEmpty) return RectangleF.Empty;
            var bounds = card.Bounds;
            bounds.Offset(node.X - card.Node.Bounds.X, node.Y - card.Node.Bounds.Y);
            return bounds;
        }

        private Chapter ChapterAt(Point screen, PointF point) {
            foreach (Chapter chapter in chapters.Values) {
                if (detail != null && chapter != detail) continue;
                if (ChapterBadge(chapter).Contains(screen) ||
                    (detail == null && zoom < .40f && chapter.Bounds.Contains(point))) return chapter;
            }
            return null;
        }

        private void Fit(RectangleF bounds, bool readable = false) {
            fitBounds = bounds;
            fitReadable = readable;
            if (bounds.IsEmpty || Width <= 1 || Height <= 1) return;
            zoom = Math.Min(1.35f, FitScale(bounds));
            if (readable) zoom = Math.Max(.76f, zoom);
            float left = Math.Max(detail == null ? 26 : 10, (Width - bounds.Width * zoom) / 2);
            origin = new PointF(left - bounds.Left * zoom,
                (Height - bounds.Height * zoom) / 2 - bounds.Top * zoom);
            Invalidate();
            if (ZoomChanged != null) ZoomChanged(this, EventArgs.Empty);
        }

        private float FitScale(RectangleF bounds) {
            float margin=detail!=null && (Height<330 || Width<780)?20f:52f;
            return Math.Max(.025f, Math.Min((Width - margin) / bounds.Width, (Height - margin) / bounds.Height));
        }

        public void ZoomBy(float factor) { ZoomAt(new PointF(Width / 2f, Height / 2f), factor); }

        private void ZoomAt(PointF at, float factor) {
            if (world.IsEmpty) return;
            var anchor = ToWorld(at);
            fitBounds = RectangleF.Empty;
            zoom = Math.Max(FitScale(detail == null ? world : detail.DetailBounds) * .55f,
                Math.Min(2.5f, zoom * factor));
            origin = new PointF(at.X - anchor.X * zoom, at.Y - anchor.Y * zoom);
            Invalidate();
            if (ZoomChanged != null) ZoomChanged(this, EventArgs.Empty);
        }

        private PointF ToWorld(PointF p) {
            return new PointF((p.X - origin.X) / zoom, (p.Y - origin.Y) / zoom);
        }

        private void Pan(float x, float y) {
            fitBounds = RectangleF.Empty;
            origin = new PointF(origin.X + x, origin.Y + y);
            Invalidate();
        }

        protected override void OnResize(EventArgs e) {
            base.OnResize(e);
            if (!fitBounds.IsEmpty) Fit(fitBounds, fitReadable);
        }

        protected override void OnMouseWheel(MouseEventArgs e) {
            ZoomAt(e.Location, (float)Math.Pow(1.16, e.Delta / 120.0));
        }

        protected override void OnMouseDown(MouseEventArgs e) {
            if (e.Button != MouseButtons.Left && e.Button != MouseButtons.Middle) return;
            Focus();
            heldButton = e.Button;
            pressed = last = e.Location;
            isPressing = true;
            dragged = false;
            Capture = true;
        }

        protected override void OnMouseMove(MouseEventArgs e) {
            if (!isPressing) {
                var point = ToWorld(e.Location);
                bool overCard = cards.Exists(card => CardBounds(card).Contains(point));
                bool overChapter = ChapterAt(e.Location, point) != null;
                Cursor = overCard || overChapter ? Cursors.Hand : Cursors.Default;
                return;
            }
            if (!dragged && Math.Abs(e.X - pressed.X) + Math.Abs(e.Y - pressed.Y) < 5) return;
            dragged = true;
            Cursor = Cursors.SizeAll;
            Pan(e.X - last.X, e.Y - last.Y);
            last = e.Location;
        }

        protected override void OnMouseUp(MouseEventArgs e) {
            if (!isPressing || e.Button != heldButton) return;
            bool click = !dragged && heldButton == MouseButtons.Left;
            isPressing = false;
            Capture = false;
            Cursor = Cursors.Default;
            if (!click) return;
            var point = ToWorld(e.Location);
            Chapter chapter = ChapterAt(e.Location, point);
            if (chapter != null) ShowChapter(chapter.Id);
            else Select(cards.Find(card => CardBounds(card).Contains(point)));
        }

        protected override void OnMouseCaptureChanged(EventArgs e) {
            base.OnMouseCaptureChanged(e);
            if (Capture) return;
            isPressing = false;
            Cursor = Cursors.Default;
        }

        protected override bool IsInputKey(Keys keyData) {
            if (keyData == Keys.Left || keyData == Keys.Right ||
                keyData == Keys.Up || keyData == Keys.Down) return true;
            return base.IsInputKey(keyData);
        }

        protected override void OnKeyDown(KeyEventArgs e) {
            switch (e.KeyCode) {
                case Keys.Left: Pan(64, 0); break;
                case Keys.Right: Pan(-64, 0); break;
                case Keys.Up: Pan(0, 64); break;
                case Keys.Down: Pan(0, -64); break;
                case Keys.Home: FitAll(); break;
                case Keys.OemOpenBrackets:
                case Keys.OemCloseBrackets:
                    var visibleCards = detail == null ? cards :
                        cards.FindAll(candidate => detail.DetailNodes.ContainsKey(candidate.Node.Id));
                    if (visibleCards.Count == 0) return;
                    int step = e.KeyCode == Keys.OemOpenBrackets ? -1 : 1;
                    int index = selected == null ? 0 :
                        (visibleCards.IndexOf(selected) + step + visibleCards.Count) % visibleCards.Count;
                    Card card = visibleCards[index];
                    var focus = NodeBounds(card.Node);
                    focus.Inflate(95, 85);
                    Fit(focus);
                    Select(card);
                    break;
                default: base.OnKeyDown(e); return;
            }
            e.Handled = true;
        }

        private void Select(Card card) {
            if (selected == card) return;
            selected = card;
            NotifySelection();
        }

        private void NotifySelection() {
            AccessibleDescription = SelectedCaption + " " + SelectionRestriction;
            Invalidate();
            if (SelectionChanged != null) SelectionChanged(this, EventArgs.Empty);
        }

        protected override void OnPaint(PaintEventArgs e) {
            var g = e.Graphics;
            g.Clear(surface);
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.AntiAliasGridFit;
            DrawGrid(g);
            g.TranslateTransform(origin.X, origin.Y);
            g.ScaleTransform(zoom, zoom);
            var corner = ToWorld(new PointF(Width, Height));
            var start = ToWorld(PointF.Empty);
            var visible = RectangleF.FromLTRB(start.X, start.Y, corner.X, corner.Y);
            foreach (Chapter chapter in chapters.Values) {
                if (detail != null && chapter != detail) continue;
                var bounds = detail == null ? chapter.Bounds : detail.DetailBounds;
                if (bounds.IntersectsWith(visible))
                    Shape(g, bounds, 17, Color.FromArgb(16, 32, 41), Color.FromArgb(36, 68, 79), 1.6f);
            }
            DrawLinks(g);
            using (Font small = detail != null && zoom < .78f ?
                new Font("Segoe UI", Math.Min(25,11f/zoom),FontStyle.Regular,GraphicsUnit.Pixel) : null) {
            foreach (Checkpoint node in nodes.Values) {
                var bounds = NodeBounds(node);
                if (bounds.IsEmpty || !bounds.IntersectsWith(visible)) continue;
                Shape(g, bounds, 10, Color.FromArgb(26, 47, 58), Color.FromArgb(56, 80, 101), 1.3f);
                if (zoom >= .40f)
                    Print(g, node.Id, small ?? strong, muted, new RectangleF(bounds.X + 10, bounds.Y + 1, 110, 28));
                foreach (Card card in node.Cards) DrawCard(g, card,small);
            }
            }
            g.ResetTransform();
            foreach (Chapter chapter in chapters.Values) {
                if (detail == null ? !chapter.Bounds.IntersectsWith(visible) : chapter != detail) continue;
                var box = ChapterBadge(chapter);
                Shape(g, box, 5, Color.FromArgb(35, 75, 82), Color.Transparent, 0);
                Print(g, StoryLanguage.Chapter(chapter.Id), overview, text, box, true);
            }
        }

        private RectangleF ChapterBadge(Chapter chapter) {
            if (chapter == detail)
                return new RectangleF(origin.X + 30 * zoom, origin.Y + 21 * zoom, 98, 22);
            float height = zoom < .40f ? Math.Min(22, Math.Max(16, 160 * zoom)) : 22;
            float top = origin.Y + chapter.Bounds.Y * zoom + (zoom < .40f ? -height : 3);
            return new RectangleF(origin.X + chapter.Bounds.X * zoom + 5, top, 98, height);
        }

        private void DrawGrid(Graphics g) {
            float pitch = Math.Max(18, 96 * zoom);
            float startX = (origin.X % pitch + pitch) % pitch;
            float startY = (origin.Y % pitch + pitch) % pitch;
            using (var brush = new SolidBrush(Color.FromArgb(37, 58, 65))) {
                for (float y = startY; y < Height; y += pitch)
                    for (float x = startX; x < Width; x += pitch) g.FillEllipse(brush, x, y, 2, 2);
            }
        }

        private void DrawLinks(Graphics g) {
            using (var straight = new Pen(Color.FromArgb(78, 115, 137), Math.Max(2, 1 / zoom)))
            using (var branch = new Pen(Color.FromArgb(89, 180, 177), Math.Max(3, 1.35f / zoom))) {
                foreach (Checkpoint node in nodes.Values) {
                    var bounds = NodeBounds(node);
                    if (bounds.IsEmpty) continue;
                    float x = bounds.Right, y = bounds.Y + 71;
                    foreach (string next in node.Next) {
                        RectangleF target = NodeBounds(nodes[next]);
                        if (target.IsEmpty ||
                            (detail != null && (target.Y != bounds.Y || target.Left <= x))) continue;
                        float end = target.Left, endY = target.Y + 71, mid = (x + end) / 2;
                        g.DrawBezier(y == endY ? straight : branch, x, y, mid, y, mid, endY, end, endY);
                    }
                }
            }
        }

        private void DrawCompactCard(Graphics g,Card card,RectangleF box,Font small,Color accent,bool available) {
            string kind;
            switch(card.Kind) {
                case "chase": kind=T("Trace","追逐战"); break;
                case "virus": kind=T("Override","病毒入侵"); break;
                case "hardware": kind=T("Hardware","硬件破解"); break;
                case "film": kind=T("Film","影片"); break;
                case "choice": kind=T("Choice","剧情选择"); break;
                default: kind=KindName(card.Kind); break;
            }
            string number=card.Number>0?card.Number.ToString("00"):"";
            if(!available) {
                Print(g,number,small,muted,new RectangleF(box.X,box.Y+2,box.Width,32),true);
                Print(g,kind,small,text,new RectangleF(box.X,box.Y+36,box.Width,32),true);
                Print(g,T("Locked","未解锁"),small,muted,new RectangleF(box.X,box.Y+70,box.Width,32),true);
                return;
            }
            if(card.Kind=="film" && card.Preview!=null){
                g.InterpolationMode=InterpolationMode.HighQualityBilinear;
                g.DrawImage(card.Preview,new RectangleF(box.X+5,box.Y+10,box.Width-10,79));
                var badge=new RectangleF(box.X+5,box.Y+4,44,34);
                Shape(g,badge,4,Color.FromArgb(235,15,26,40),Color.Transparent,0);
                Print(g,number,small,text,badge,true);
                return;
            }
            if(card.Kind=="choice") { Print(g,kind,small,text,box,true); return; }
            Image icon;
            if(puzzleIcons.TryGetValue(card.Kind,out icon)){
                g.InterpolationMode=InterpolationMode.HighQualityBilinear;
                float scale=Math.Min(74f/icon.Width,54f/icon.Height);
                float w=scale*icon.Width,h=scale*icon.Height;
                g.DrawImage(icon,new RectangleF(box.X+(90-w)/2,box.Y+(66-h)/2,w,h));
            }
            Print(g,number,small,accent,new RectangleF(box.Right-58,box.Y+5,54,54),true);
            Print(g,kind,small,text,new RectangleF(box.X+2,box.Y+64,box.Width-4,38),true);
        }

        private void DrawCard(Graphics g, Card card, Font small) {
            RectangleF box = CardBounds(card);
            Color accent = Accent(card.Kind);
            bool film = card.Kind == "film";
            Shape(g, box, 7, cardBack, card == selected ? selectedColor : Color.FromArgb(63, 86, 109),
                card == selected ? 3f : 1.4f);
            if (small!=null) {
                DrawCompactCard(g,card,box,small,accent,IsAvailable(card));
                return;
            }
            if (!IsAvailable(card)) {
                if (card.Number>0) Print(g,card.Number.ToString("00"),label,muted,new RectangleF(box.X,box.Y+8,box.Width,20),true);
                Print(g,KindName(card.Kind),strong,text,new RectangleF(box.X+3,box.Y+32,box.Width-6,27),true);
                Print(g,T("Locked", "未解锁"),label,muted,new RectangleF(box.X+8,box.Y+70,box.Width-16,23),true);
                return;
            }
            if (card.Kind == "choice") {
                Print(g, T("Story Choice", "剧情选择"), strong, text, new RectangleF(box.X + 8, box.Y + 40, box.Width - 16, 30), true);
                return;
            }
            if (film && card.Preview != null) {
                var image = new RectangleF(box.X + 3, box.Y + 3, box.Width - 6, 81);
                g.InterpolationMode = InterpolationMode.HighQualityBilinear;
                g.DrawImage(card.Preview, image);
            } else if (film) {
                Print(g, T("Cutscene", "影片"), strong, muted, new RectangleF(box.X, box.Y + 30, box.Width, 28), true);
            } else if (card.Number > 0) {
                var symbol = new RectangleF(box.X + 10, box.Y + 8, 58, 47);
                Shape(g, symbol, 6, Color.FromArgb(15, 28, 44), Color.FromArgb(56, 80, 101), 1.4f);
                Image icon;
                if (puzzleIcons.TryGetValue(card.Kind, out icon)) {
                    float scale = Math.Min(50f / icon.Width, 42f / icon.Height);
                    float w = icon.Width * scale, h = icon.Height * scale;
                    g.InterpolationMode = InterpolationMode.HighQualityBilinear;
                    g.DrawImage(icon, new RectangleF(symbol.X + (symbol.Width - w) / 2,
                        symbol.Y + (symbol.Height - h) / 2, w, h));
                }
                Print(g, KindName(card.Kind), strong, text,
                    new RectangleF(box.X + 10, box.Y + 55, box.Width - 20, 26));
            }
            if (card.Number > 0) {
                var badge = film ? new RectangleF(box.X + 8, box.Y + 8, 33, 23) :
                    new RectangleF(box.Right - 50, box.Y + 11, 38, 34);
                Shape(g, badge, 5, Color.FromArgb(235, 15, 26, 40), Color.Transparent, 0);
                Print(g, card.Number.ToString("00"), strong, film ? text : accent, badge, true);
            }
            if (zoom >= .38f)
                Print(g, film ? KindName(card.Kind) + "  " + card.Number.ToString("00") :
                    T("Minigame", "小游戏") + "  " + card.Number.ToString("00"), label, film ? text : muted,
                    new RectangleF(box.X + 9, box.Bottom - 24, box.Width - 18, 21));
        }

        private static string KindName(string kind) {
            switch (kind) {
                case "chase": return T("Trace Route", "追逐战");
                case "virus": return T("System Override", "病毒入侵");
                case "hardware": return T("Hardware Crack", "硬件破解");
                case "film": return T("Cutscene", "影片");
                default: return T("Checkpoint", "节点");
            }
        }

        private static Color Accent(string kind) {
            if (kind == "chase") return Color.FromArgb(110, 192, 244);
            if (kind == "hardware") return Color.FromArgb(242, 182, 121);
            return Color.FromArgb(130, 212, 188);
        }

        private static void Print(Graphics g, string value, Font font, Color color, RectangleF rectangle,
            bool center = false) {
            using (var brush = new SolidBrush(color))
            using (var style = new StringFormat {
                Alignment = center ? StringAlignment.Center : StringAlignment.Near,
                LineAlignment = StringAlignment.Center, Trimming = StringTrimming.EllipsisCharacter,
                FormatFlags = StringFormatFlags.NoWrap
            }) g.DrawString(value, font, brush, rectangle, style);
        }

        private static void Shape(Graphics g, RectangleF box, float radius, Color fill, Color border,
            float thickness) {
            float size = radius * 2;
            using (var path = new GraphicsPath()) {
                path.AddArc(box.X, box.Y, size, size, 180, 90);
                path.AddArc(box.Right - size, box.Y, size, size, 270, 90);
                path.AddArc(box.Right - size, box.Bottom - size, size, size, 0, 90);
                path.AddArc(box.X, box.Bottom - size, size, size, 90, 90);
                path.CloseFigure();
                using (var brush = new SolidBrush(fill)) g.FillPath(brush, path);
                if (thickness > 0) using (var pen = new Pen(border, thickness)) g.DrawPath(pen, path);
            }
        }

        protected override void Dispose(bool disposing) {
            if (disposing) {
                foreach (Card card in cards) if (card.Preview != null) card.Preview.Dispose();
                foreach (Image icon in puzzleIcons.Values) icon.Dispose();
                label.Dispose();
                strong.Dispose();
                overview.Dispose();
            }
            base.Dispose(disposing);
        }
    }
}

namespace Hleig.Navigation {
    using System;
    using System.Collections.Generic;
    using System.Drawing;
    using System.Windows.Forms;

    public static class StoryLanguage {
        public static bool Chinese { get; set; }
        public static bool PauseControl { get; set; }
        public static string Pick(string en, string zh) { return Chinese ? zh : en; }
        public static string Chapter(string id) {
            if (!Chinese) return (id.Length==1?"Chapter ":"Route ") + id;
            return id.Length == 1 ? "第" + "一二三四"[id[0] - '1'] + "章" : "路线 " + id;
        }
    }

    public sealed class StoryAction : Button {
        protected override void OnPaint(PaintEventArgs e) {
            if (Enabled) { base.OnPaint(e); return; }
            e.Graphics.Clear(Color.FromArgb(25,43,52));
            var bounds=ClientRectangle;
            bounds.Inflate(-12,0);
            TextRenderer.DrawText(e.Graphics,Text,Font,bounds,Color.FromArgb(154,178,185),
                TextFormatFlags.SingleLine|TextFormatFlags.Left|TextFormatFlags.VerticalCenter|
                TextFormatFlags.EndEllipsis|TextFormatFlags.NoPrefix);
        }
    }

    // Regular WinForms buttons preserve keyboard focus and screen-reader support.
    public sealed class StoryToolbar : Panel {
        private static readonly Color background = Color.FromArgb(15, 30, 38);
        private static readonly Color idle = Color.FromArgb(28, 47, 57);
        private static readonly Color hover = Color.FromArgb(43, 71, 82);
        private static readonly Color accent = Color.FromArgb(118, 227, 210);
        private static readonly Color ink = Color.FromArgb(226, 240, 243);
        private readonly CampaignCanvas map;
        private readonly Button[] chapters = new Button[4], routes = new Button[4];
        private readonly Label left = new Label(), count = new Label(), zoom = new Label();
        private readonly Button overview, plus, minus;
        private readonly Dictionary<char,string> last = new Dictionary<char,string>();
        private string visible = null;

        private static string T(string en, string zh) { return StoryLanguage.Pick(en,zh); }
        public StoryToolbar(CampaignCanvas canvas) {
            map = canvas;
            Name = "story-navigation";
            AccessibleName = T("Chapters and routes","章节和路线");
            DoubleBuffered = true;
            BackColor = background;
            ForeColor = ink;
            Dock = DockStyle.Fill;
            Margin = new Padding(3,1,3,1);
            for (int n=0; n<4; n++) {
                char id = (char)('1' + n);
                Button tab = AddTab("chapter-"+id, StoryLanguage.Chapter(id.ToString()));
                tab.Click += delegate {
                    string target;
                    if (last.TryGetValue(id,out target)) map.ShowChapter(target);
                    else map.ShowChapterGroup(id);
                    map.Focus();
                };
                chapters[n] = tab;
            }
            for (int i=0; i<4; i++) {
                Button target = AddTab("route-slot-"+i, "");
                target.Click += delegate {
                    string id = target.Tag as string;
                    if (!String.IsNullOrEmpty(id)) map.ShowChapter(id);
                    map.Focus();
                };
                routes[i]=target;
            }
            overview = AddTab("overview",T("Overview","全图"));
            overview.Click += delegate { map.FitAll(); map.Focus(); };
            minus = AddTab("zoom-out","−");
            minus.AccessibleName = T("Zoom out","缩小");
            minus.Click += delegate { map.ZoomBy(.8f); map.Focus(); };
            plus = AddTab("zoom-in","+");
            plus.AccessibleName = T("Zoom in","放大");
            plus.Click += delegate { map.ZoomBy(1.25f); map.Focus(); };
            foreach(Label target in new Label[]{left,count,zoom}) {
                target.ForeColor = Color.FromArgb(173,203,211);
                target.AutoEllipsis = true;
                target.TextAlign=ContentAlignment.MiddleLeft;
                Controls.Add(target);
            }
            count.TextAlign=ContentAlignment.MiddleRight;
            zoom.TextAlign=ContentAlignment.MiddleCenter;
            zoom.AccessibleName=T("Canvas zoom","缩放比例");
            map.ZoomChanged += RefreshState;
            RefreshState(this,EventArgs.Empty);
            Arrange();
        }

        protected override void Dispose(bool disposing) {
            if (disposing && map!=null) map.ZoomChanged-=RefreshState;
            base.Dispose(disposing);
        }

        private Button AddTab(string name,string label) {
            var b=new Button();
            b.Name = name;
            b.UseVisualStyleBackColor = false;
            b.FlatStyle=FlatStyle.Flat;
            b.FlatAppearance.BorderSize=0;
            b.Cursor=Cursors.Hand;
            b.Text=b.AccessibleName=label;
            b.TabIndex=Controls.Count;
            b.AutoEllipsis=true;
            b.UseMnemonic=false;
            PaintTab(b,false);
            Controls.Add(b);
            return b;
        }

        private static void PaintTab(Button b,bool active) {
            b.BackColor=active?accent:idle;
            b.ForeColor=active?background:ink;
            b.FlatAppearance.MouseOverBackColor=active?Color.FromArgb(157,240,226):hover;
            b.FlatAppearance.MouseDownBackColor=active?Color.FromArgb(93,195,183):Color.FromArgb(47,87,98);
            b.AccessibleDescription=active?T("Selected","已选中"):"";
        }

        private void RefreshState(object sender, EventArgs e) {
            zoom.Text=map.ZoomText;
            string current=map.ActiveRoute;
            if (current==visible) return;
            visible=current;
            bool all=visible.Length==0;
            bool branches=visible.Length==2;
            if (!all) last[visible[0]]=visible;
            PaintTab(overview,all);
            for(int i=0;i<4;i++) {
                PaintTab(chapters[i],!all && visible[0]==i+'1');
                string id=branches?visible[0].ToString()+(char)('A'+i):"";
                bool available=branches && map.HasRoute(id);
                routes[i].Visible=available;
                routes[i].Tag=available?id:null;
                routes[i].Text=available?id:"";
                routes[i].AccessibleName=available?T("Route ","路线 ")+id:"";
                PaintTab(routes[i],available && id==visible);
            }
            left.Text=all?T("All routes","全部路线"):branches?T("Route","路线"):StoryLanguage.Chapter(visible);
            count.Text=map.RouteSummary(false);
            Arrange();
        }

        protected override void OnSizeChanged(EventArgs e) {
            base.OnSizeChanged(e);
            if (plus!=null) Arrange();
        }

        private void Arrange() {
            int w=ClientSize.Width, h=ClientSize.Height;
            if (w<1 || h<1) return;
            bool compact=w<586;
            int h1=Math.Min(34,Math.Max(1,(h-4)/2));
            int h2=Math.Max(1,h-h1-5);
            int step=compact?28:32, gap=compact?3:5;
            int overviewWidth=compact?72:88, pct=compact?0:56;
            int section=Math.Max(4,w-(2*step+3*gap+pct+overviewWidth+8));
            for(int i=0;i<4;i++){
                int x=section*i/4;
                chapters[i].SetBounds(x,0,Math.Max(1,section*(i+1)/4-x-gap),h1);
            }
            int x0=section+8;
            overview.SetBounds(x0,0,overviewWidth,h1); x0+=overviewWidth+gap*2;
            minus.SetBounds(x0,0,step,h1); x0+=step;
            zoom.Visible=!compact;
            zoom.SetBounds(x0,0,pct,h1);
            plus.SetBounds(x0+pct+gap,0,step,h1);
            int y=h1+5;
            int start=visible!=null && visible.Length==2?56:94;
            left.SetBounds(4,y,start-6,h2);
            int chip=compact?40:54;
            for(int i=0;i<4;i++) if (routes[i].Tag!=null) {
                routes[i].SetBounds(start,y,chip,h2);
                start+=chip+gap;
            }
            int available=Math.Max(1,w-start-10);
            count.SetBounds(start+3,y,available,h2);
            string full=map.RouteSummary(false);
            count.Text=TextRenderer.MeasureText(full,Font).Width<=available?full:map.RouteSummary(true);
            count.AccessibleName=full;
        }
    }
}
