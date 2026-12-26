package com.hleig.xbox360;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/** Receives bounded host-scene snapshots from the recompiled guest thread. */
final class HostSceneBridge {
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static final HardwareCrackPresentation HARDWARE_CRACK =
            new HardwareCrackPresentation();
    private static volatile HardwareCrackOverlayView hardwareCrackOverlay;
    private static volatile PacketAttackShadowOverlayView packetAttackShadowOverlay;
    private static volatile SystemOverridePreviewView systemOverridePreview;

    private HostSceneBridge() {}

    static void attachHardwareCrackOverlay(HardwareCrackOverlayView overlay) {
        hardwareCrackOverlay = overlay;
    }

    static void detachHardwareCrackOverlay(HardwareCrackOverlayView overlay) {
        if (hardwareCrackOverlay == overlay) {
            hardwareCrackOverlay = null;
            overlay.clearSnapshot();
        }
    }

    static void setHardwareCrackWindowActive(boolean active) {
        boolean hadFrame = HARDWARE_CRACK.setActive(active);
        if (!active) {
            if (hadFrame) {
                nativeHardwareCrackWindowPaused();
            }
            HardwareCrackOverlayView overlay = hardwareCrackOverlay;
            if (overlay != null) {
                overlay.clearSnapshot();
            }
        }
    }

    private static native void nativeHardwareCrackWindowPaused();
    private static native void nativeHardwareCrackFrameCommitted(long ticket, long lease);

    static boolean isCurrentHardwareCrack(
            HardwareCrackOverlayView overlay, HardwareCrackPresentation.Frame frame) {
        return overlay == hardwareCrackOverlay
                && HARDWARE_CRACK.isCurrent(frame, SystemClock.uptimeMillis());
    }

    static boolean isLiveHardwareCrack(
            HardwareCrackOverlayView overlay, HardwareCrackPresentation.Frame frame) {
        return overlay == hardwareCrackOverlay
                && HARDWARE_CRACK.isLive(frame, SystemClock.uptimeMillis());
    }

    static void onHardwareCrackFrameCommitted(
            HardwareCrackOverlayView overlay, HardwareCrackPresentation.Frame frame) {
        if (isLiveHardwareCrack(overlay, frame)) {
            android.util.Log.d("HLEIG-HWC-VIEW", "android_commit ticket=" + frame.ticket);
            nativeHardwareCrackFrameCommitted(frame.ticket, frame.lease);
        }
    }

    public static void revokeHardwareCrack(long ticket) {
        if (!HARDWARE_CRACK.revoke(ticket)) {
            return;
        }
        MAIN_HANDLER.post(() -> {
            HardwareCrackOverlayView overlay = hardwareCrackOverlay;
            if (overlay != null) {
                overlay.clearRevokedSnapshot();
            }
        });
    }

    static void attachPacketAttackShadowOverlay(
            PacketAttackShadowOverlayView overlay) {
        packetAttackShadowOverlay = overlay;
    }

    static void detachPacketAttackShadowOverlay(
            PacketAttackShadowOverlayView overlay) {
        if (packetAttackShadowOverlay == overlay) {
            packetAttackShadowOverlay = null;
        }
    }

    static void attachSystemOverridePreview(SystemOverridePreviewView view) {
        systemOverridePreview = view;
    }

    static void detachSystemOverridePreview(SystemOverridePreviewView view) {
        if (systemOverridePreview == view) systemOverridePreview = null;
    }

    public static void publishSystemOverride(byte[] board, byte[] pads, int step) {
        SystemOverridePreviewView view = systemOverridePreview;
        if (view == null) return;
        SystemOverridePreviewSnapshot snapshot = SystemOverridePreviewSnapshot.read(board, pads, step);
        if (snapshot != null) view.offer(snapshot);
    }

    public static void publishHardwareCrack(
            int[] fields,
            float[] floats,
            int[] cellTypes,
            int[] cellOwners,
            int[] cellFlags,
            long pathHash,
            String path,
            long ticket,
            long lease,
            int validityMillis) {
        HardwareCrackOverlayView overlay = hardwareCrackOverlay;
        HardwareCrackSnapshot snapshot = HardwareCrackSnapshot.fromPublish(
                fields, floats, cellTypes, cellOwners, cellFlags,
                pathHash, path);
        if (overlay == null || snapshot == null || validityMillis <= 0) {
            return;
        }
        HardwareCrackPresentation.Frame frame = new HardwareCrackPresentation.Frame(
                ticket, lease, SystemClock.uptimeMillis() + validityMillis, snapshot);
        if (HARDWARE_CRACK.offer(frame) && HARDWARE_CRACK.requestDispatch()) {
            MAIN_HANDLER.post(() -> {
                HardwareCrackPresentation.Frame next =
                        HARDWARE_CRACK.takeForDispatch(SystemClock.uptimeMillis());
                HardwareCrackOverlayView target = hardwareCrackOverlay;
                if (target != null && next != null && isCurrentHardwareCrack(target, next)) {
                    target.updateSnapshot(next);
                }
            });
        }
    }

    public static void publishPacketAttack(
            int[] fields, float[] frame, long sequence) {
        PacketAttackShadowOverlayView overlay = packetAttackShadowOverlay;
        PacketAttackShadowSnapshot snapshot =
                PacketAttackShadowSnapshot.fromPublish(fields, frame, sequence);
        if (overlay == null || snapshot == null) {
            return;
        }
        MAIN_HANDLER.post(() -> overlay.updateSnapshot(snapshot));
    }
}
