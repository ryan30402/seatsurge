package com.seatsurge.queue;

/**
 * Where a buyer stands in an event's waiting room.
 *
 * @param position             1-based place in line while {@link State#WAITING}, otherwise 0
 * @param admittedSecondsLeft  how long the shopping window stays open while {@link State#ADMITTED}
 */
public record QueueStatus(State state, long position, long admittedSecondsLeft) {

    public enum State {
        /** This event has no waiting room; buy directly. */
        NOT_REQUIRED,
        /** Not in line yet. */
        NOT_QUEUED,
        WAITING,
        /** It is this buyer's turn: seat holds are accepted until the window closes. */
        ADMITTED
    }

    public static QueueStatus notRequired() {
        return new QueueStatus(State.NOT_REQUIRED, 0, 0);
    }

    public static QueueStatus notQueued() {
        return new QueueStatus(State.NOT_QUEUED, 0, 0);
    }

    public static QueueStatus waiting(long position) {
        return new QueueStatus(State.WAITING, position, 0);
    }

    public static QueueStatus admitted(long secondsLeft) {
        return new QueueStatus(State.ADMITTED, 0, Math.max(0, secondsLeft));
    }
}
