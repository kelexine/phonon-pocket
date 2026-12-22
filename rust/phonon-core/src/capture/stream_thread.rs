// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-22
// Purpose: Own a thread-bound resource (such as a cpal stream) on a dedicated thread.

use std::sync::Mutex;
use std::sync::mpsc::{self, Sender};
use std::thread::{self, JoinHandle};

use crate::error::{Error, Result};

/// `Send` handle to a value that must be created and dropped on one thread.
pub(crate) struct StreamThread {
    shutdown: Mutex<Option<Sender<()>>>,
    worker: Option<JoinHandle<()>>,
}

impl StreamThread {
    /// Run `build` on a new thread and keep its result alive there until [`Self::shutdown`]
    /// or drop. Errors from `build` are returned to the caller.
    pub(crate) fn spawn<T: 'static>(
        build: impl FnOnce() -> Result<T> + Send + 'static,
    ) -> Result<Self> {
        let (ready_tx, ready_rx) = mpsc::sync_channel::<Result<()>>(1);
        let (shutdown_tx, shutdown_rx) = mpsc::channel::<()>();
        let worker = thread::Builder::new()
            .name("audio-stream".into())
            .spawn(move || match build() {
                Ok(resource) => {
                    if ready_tx.send(Ok(())).is_ok() {
                        // Returns once the sender is dropped.
                        let _ = shutdown_rx.recv();
                    }
                    drop(resource);
                }
                Err(e) => {
                    let _ = ready_tx.send(Err(e));
                }
            })
            .map_err(|e| Error::Playback(format!("failed to spawn audio thread: {e}")))?;
        ready_rx
            .recv()
            .map_err(|_| Error::Playback("audio thread exited during setup".into()))??;
        Ok(Self {
            shutdown: Mutex::new(Some(shutdown_tx)),
            worker: Some(worker),
        })
    }

    /// Ask the owner thread to drop the resource. Safe to call repeatedly.
    pub(crate) fn shutdown(&self) {
        self.shutdown
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner)
            .take();
    }
}

impl Drop for StreamThread {
    fn drop(&mut self) {
        self.shutdown();
        if let Some(worker) = self.worker.take() {
            let _ = worker.join();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::marker::PhantomData;
    use std::sync::mpsc::Receiver;

    /// `!Send` stand-in for a cpal stream; its sender closes when it is dropped.
    struct Resource(#[allow(dead_code)] Sender<u8>, PhantomData<*mut ()>);

    fn open() -> (StreamThread, Receiver<u8>) {
        let (tx, rx) = mpsc::channel();
        let owner = StreamThread::spawn(move || Ok(Resource(tx, PhantomData))).unwrap();
        (owner, rx)
    }

    fn assert_send<T: Send>() {}

    #[test]
    fn handle_is_send() {
        assert_send::<StreamThread>();
    }

    #[test]
    fn shutdown_releases_the_resource_and_is_repeatable() {
        let (owner, rx) = open();
        owner.shutdown();
        owner.shutdown();
        assert!(rx.recv().is_err(), "a blocked reader must wake up");
    }

    #[test]
    fn drop_releases_the_resource_before_returning() {
        let (owner, rx) = open();
        drop(owner);
        assert_eq!(rx.try_recv(), Err(mpsc::TryRecvError::Disconnected));
    }

    #[test]
    fn build_errors_reach_the_caller() {
        let result = StreamThread::spawn(|| Err::<(), _>(Error::Playback("no mic".into())));
        assert!(result.err().unwrap().to_string().contains("no mic"));
    }
}
