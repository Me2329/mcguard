package com.mcserver.mcguard.platform;

/** A cancellable scheduled task, independent of the scheduler implementation. */
public interface TaskHandle {

    TaskHandle NONE = new TaskHandle() {
        @Override
        public void cancel() {
        }

        @Override
        public boolean isCancelled() {
            return true;
        }
    };

    void cancel();

    boolean isCancelled();
}
