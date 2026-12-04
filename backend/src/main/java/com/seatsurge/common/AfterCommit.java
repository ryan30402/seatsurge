package com.seatsurge.common;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Runs side effects that must not happen unless the database transaction commits:
 * cache eviction, Redis updates, live seat-map broadcasts.
 *
 * <p>Doing these inside the transaction would be wrong in both directions. If the
 * transaction rolls back, other users were already told about a change that never
 * happened; and a cache evicted before commit can be refilled with the old row by a
 * concurrent reader.
 */
public final class AfterCommit {

    private AfterCommit() {
    }

    public static void run(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
