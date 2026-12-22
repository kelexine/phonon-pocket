// Author: kelexine <https://github.com/kelexine>
// Date: 2026-12-22
// Purpose: Bounded lock-free float sample ring buffer for real-time audio callbacks.

use std::sync::atomic::{AtomicU32, AtomicU64, AtomicUsize, Ordering};

/// Bounded lock-free MPMC ring buffer of `f32` audio samples.
///
/// Every cell is atomic, so the audio callback can pop samples without locking or
/// allocating. Producers see an explicit `false`/short count when the ring is full and
/// apply backpressure. [`SampleRingBuffer::flush`] advances an epoch so in-flight
/// producers detect interruption and stop pushing stale audio.
pub struct SampleRingBuffer {
    cells: Box<[Cell]>,
    mask: usize,
    enqueue_pos: AtomicUsize,
    dequeue_pos: AtomicUsize,
    flush_epoch: AtomicU64,
}

struct Cell {
    sequence: AtomicUsize,
    sample_bits: AtomicU32,
}

impl SampleRingBuffer {
    /// Create a ring buffer with `capacity` rounded up to the next power of two (minimum 2).
    #[must_use]
    pub fn with_capacity(capacity: usize) -> Self {
        let capacity = capacity.max(2).next_power_of_two();
        let cells = (0..capacity)
            .map(|index| Cell {
                sequence: AtomicUsize::new(index),
                sample_bits: AtomicU32::new(0),
            })
            .collect::<Vec<_>>()
            .into_boxed_slice();
        Self {
            cells,
            mask: capacity - 1,
            enqueue_pos: AtomicUsize::new(0),
            dequeue_pos: AtomicUsize::new(0),
            flush_epoch: AtomicU64::new(0),
        }
    }

    #[must_use]
    pub fn capacity(&self) -> usize {
        self.cells.len()
    }

    /// Monotonic counter incremented by [`Self::flush`] to cancel in-flight pushes.
    #[must_use]
    pub fn flush_epoch(&self) -> u64 {
        self.flush_epoch.load(Ordering::Acquire)
    }

    /// Push one sample, returning `false` when the buffer is full.
    pub fn push(&self, sample: f32) -> bool {
        let mut pos = self.enqueue_pos.load(Ordering::Relaxed);
        loop {
            let cell = &self.cells[pos & self.mask];
            let seq = cell.sequence.load(Ordering::Acquire);
            let diff = seq.wrapping_sub(pos) as isize;
            if diff == 0 {
                if self
                    .enqueue_pos
                    .compare_exchange_weak(
                        pos,
                        pos.wrapping_add(1),
                        Ordering::Relaxed,
                        Ordering::Relaxed,
                    )
                    .is_ok()
                {
                    cell.sample_bits.store(sample.to_bits(), Ordering::Relaxed);
                    cell.sequence.store(pos.wrapping_add(1), Ordering::Release);
                    return true;
                }
                pos = self.enqueue_pos.load(Ordering::Relaxed);
            } else if diff < 0 {
                return false;
            } else {
                pos = self.enqueue_pos.load(Ordering::Relaxed);
            }
        }
    }

    /// Push as many samples as fit, returning the number accepted.
    pub fn push_slice(&self, samples: &[f32]) -> usize {
        let mut pushed = 0;
        for &sample in samples {
            if !self.push(sample) {
                break;
            }
            pushed += 1;
        }
        pushed
    }

    /// Push samples until the slice is consumed, the ring fills, or `epoch` changes.
    ///
    /// Returns `(pushed, aborted)` where `aborted` is true when a concurrent flush
    /// invalidated the caller's epoch.
    #[must_use]
    pub fn push_slice_until(&self, samples: &[f32], epoch: u64) -> (usize, bool) {
        let mut pushed = 0;
        for &sample in samples {
            if self.flush_epoch() != epoch {
                return (pushed, true);
            }
            if !self.push(sample) {
                break;
            }
            pushed += 1;
        }
        (pushed, false)
    }

    /// Pop one sample, returning `None` when the buffer is empty.
    #[must_use]
    pub fn pop(&self) -> Option<f32> {
        let mut pos = self.dequeue_pos.load(Ordering::Relaxed);
        loop {
            let cell = &self.cells[pos & self.mask];
            let seq = cell.sequence.load(Ordering::Acquire);
            let diff = seq.wrapping_sub(pos.wrapping_add(1)) as isize;
            if diff == 0 {
                if self
                    .dequeue_pos
                    .compare_exchange_weak(
                        pos,
                        pos.wrapping_add(1),
                        Ordering::Relaxed,
                        Ordering::Relaxed,
                    )
                    .is_ok()
                {
                    let bits = cell.sample_bits.load(Ordering::Relaxed);
                    cell.sequence
                        .store(pos.wrapping_add(self.cells.len()), Ordering::Release);
                    return Some(f32::from_bits(bits));
                }
                pos = self.dequeue_pos.load(Ordering::Relaxed);
            } else if diff < 0 {
                return None;
            } else {
                pos = self.dequeue_pos.load(Ordering::Relaxed);
            }
        }
    }

    /// Pop up to `out.len()` samples, zero-filling any remainder.
    ///
    /// Returns the number of samples popped.
    pub fn pop_into_zero_fill(&self, out: &mut [f32]) -> usize {
        for index in 0..out.len() {
            match self.pop() {
                Some(sample) => out[index] = sample,
                None => {
                    out[index..].fill(0.0);
                    return index;
                }
            }
        }
        out.len()
    }

    /// Advance the flush epoch and drop all currently buffered samples.
    pub fn flush(&self) {
        self.flush_epoch.fetch_add(1, Ordering::AcqRel);
        while self.pop().is_some() {}
    }

    #[must_use]
    pub fn is_empty(&self) -> bool {
        let enq = self.enqueue_pos.load(Ordering::Acquire);
        let deq = self.dequeue_pos.load(Ordering::Acquire);
        enq == deq
    }

    /// Approximate number of buffered samples (bounded by capacity).
    #[must_use]
    pub fn len(&self) -> usize {
        let enq = self.enqueue_pos.load(Ordering::Acquire);
        let deq = self.dequeue_pos.load(Ordering::Acquire);
        enq.wrapping_sub(deq).min(self.cells.len())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;
    use std::thread;

    #[test]
    fn preserves_fifo_order_and_reports_full() {
        let ring = SampleRingBuffer::with_capacity(3);
        assert_eq!(ring.capacity(), 4);
        assert!(ring.is_empty());
        assert_eq!(ring.push_slice(&[0.25, -0.5, 0.75, 1.0, 2.0]), 4);
        assert!(!ring.push(3.0));
        assert_eq!(ring.len(), 4);

        let mut out = [9.0_f32; 5];
        assert_eq!(ring.pop_into_zero_fill(&mut out), 4);
        assert_eq!(out, [0.25, -0.5, 0.75, 1.0, 0.0]);
        assert!(ring.is_empty());
        assert_eq!(ring.pop(), None);
    }

    #[test]
    fn flush_clears_samples_and_aborts_in_flight_epoch() {
        let ring = SampleRingBuffer::with_capacity(8);
        assert_eq!(ring.push_slice(&[1.0, 2.0, 3.0]), 3);
        let epoch = ring.flush_epoch();
        ring.flush();
        assert_eq!(ring.flush_epoch(), epoch + 1);
        assert!(ring.is_empty());

        let (pushed, aborted) = ring.push_slice_until(&[4.0, 5.0], epoch);
        assert_eq!(pushed, 0);
        assert!(aborted);

        let (pushed, aborted) = ring.push_slice_until(&[4.0, 5.0], ring.flush_epoch());
        assert_eq!(pushed, 2);
        assert!(!aborted);
        assert_eq!(ring.pop(), Some(4.0));
        assert_eq!(ring.pop(), Some(5.0));
    }

    #[test]
    fn concurrent_producer_and_consumer_preserve_order() {
        const TOTAL: usize = 20_000;
        let ring = Arc::new(SampleRingBuffer::with_capacity(64));
        let producer_ring = Arc::clone(&ring);
        let producer = thread::spawn(move || {
            let mut next = 0usize;
            while next < TOTAL {
                if producer_ring.push(next as f32) {
                    next += 1;
                } else {
                    thread::yield_now();
                }
            }
        });

        let mut received = 0usize;
        while received < TOTAL {
            match ring.pop() {
                Some(sample) => {
                    assert_eq!(sample, received as f32);
                    received += 1;
                }
                None => thread::yield_now(),
            }
        }
        producer.join().expect("producer thread panicked");
        assert!(ring.is_empty());
    }
}
