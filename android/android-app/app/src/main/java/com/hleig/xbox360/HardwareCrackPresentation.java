package com.hleig.xbox360;

/** Orders guest snapshot delivery and revocation across the guest and UI threads. */
final class HardwareCrackPresentation {
    static final class Frame {
        final long ticket;
        final long lease;
        final long expiresAtMillis;
        final HardwareCrackSnapshot snapshot;

        Frame(long ticket, long lease, long expiresAtMillis, HardwareCrackSnapshot snapshot) {
            this.ticket = ticket;
            this.lease = lease;
            this.expiresAtMillis = expiresAtMillis;
            this.snapshot = snapshot;
        }
    }

    private long newestTicket;
    private long revokedThrough;
    private boolean active;
    private boolean dispatchPending;
    private Frame current;

    synchronized boolean setActive(boolean active) {
        boolean hadFrame = current != null;
        this.active = active;
        if (!active) {
            revokedThrough = newestTicket;
            current = null;
        }
        return hadFrame;
    }

    synchronized boolean offer(Frame frame) {
        if (frame.ticket <= newestTicket || frame.lease <= 0 || frame.snapshot == null) {
            return false;
        }
        // Advance the watermark even for frames delivered while paused.
        newestTicket = frame.ticket;
        if (!active) {
            revokedThrough = newestTicket;
            return false;
        }
        current = frame;
        return true;
    }

    synchronized boolean revoke(long ticket) {
        if (ticket <= revokedThrough) {
            return false;
        }
        revokedThrough = ticket;
        newestTicket = Math.max(newestTicket, ticket);
        if (current != null && current.ticket <= revokedThrough) {
            current = null;
        }
        return true;
    }

    synchronized boolean isCurrent(Frame frame, long nowMillis) {
        return current == frame && isLive(frame, nowMillis);
    }

    synchronized boolean requestDispatch() {
        if (dispatchPending) {
            return false;
        }
        dispatchPending = true;
        return true;
    }

    synchronized Frame takeForDispatch(long nowMillis) {
        dispatchPending = false;
        return isLive(current, nowMillis) ? current : null;
    }

    synchronized boolean isLive(Frame frame, long nowMillis) {
        return active && frame != null && frame.ticket > revokedThrough
                && nowMillis < frame.expiresAtMillis;
    }
}
