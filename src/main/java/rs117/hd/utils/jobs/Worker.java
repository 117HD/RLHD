package rs117.hd.utils.jobs;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import static rs117.hd.utils.HDUtils.getThreadStackTrace;
import static rs117.hd.utils.MathUtils.*;
import static rs117.hd.utils.jobs.JobSystem.VALIDATE;

@Slf4j
@RequiredArgsConstructor
public final class Worker {
	String name, pausedName;
	Thread thread;
	JobHandle handle;
	int stealTargetIdx = -1;

	final JobSystem jobSystem;
	final int workerIdx;
	final boolean lowPriority;

	final ArrayDeque<JobHandle> localWorkQueue = new ArrayDeque<>();

	final AtomicInteger queueDepth = new AtomicInteger();
	final AtomicInteger unparkedStamp = new AtomicInteger();
	final AtomicInteger parkedStamp = new AtomicInteger();

	boolean findNextStealTarget() {
		stealTargetIdx = -1;

		if (lowPriority) {
			// Once low priority workers have no work, they can help out with high priority work
			if (findStealTarget(0, jobSystem.lowPriorityWorkerStart))
				return true;

			return findStealTarget(jobSystem.lowPriorityWorkerStart, jobSystem.workerCount);
		}

		// High priority workers must never pull from low priority workers
		return findStealTarget(0, jobSystem.lowPriorityWorkerStart);
	}

	private boolean findStealTarget(int start, int end) {
		final int size = end - start;
		int bestIdx = -1;
		int bestWorkCount = 0;

		for (int i = 0; i < size; i++) {
			final int idx = start + Math.floorMod(workerIdx - start + 1 + i, size);
			if (idx == workerIdx)
				continue;

			int workCount = jobSystem.workers[idx].queueDepth.get();
			if (workCount > bestWorkCount) {
				bestWorkCount = workCount;
				bestIdx = idx;
			}
		}

		stealTargetIdx = bestIdx;
		return bestIdx >= 0;
	}

	void push(JobHandle handle) {
		// Owner pulls from the front while thieves steal from the back; this also keeps
		// high priority jobs stolen by low priority workers ahead of their own work
		synchronized (localWorkQueue) {
			localWorkQueue.addFirst(handle);
		}

		queueDepth.incrementAndGet();
		signalWork();
	}

	void signalWork() {
		if (unparkedStamp.compareAndSet(unparkedStamp.get(), parkedStamp.get()))
			LockSupport.unpark(thread);
	}

	void signalWorkIfParked() {
		int unparked = unparkedStamp.get();
		int parked = parkedStamp.get();
		if (unparked != parked && unparkedStamp.compareAndSet(unparked, parked))
			LockSupport.unpark(thread);
	}

	@SuppressWarnings("ResultOfMethodCallIgnored")
	void run() {
		init();

		while (jobSystem.active) {
			if(!acquireHandle())
				break;

			try {
				processHandle();
			} catch (InterruptedException ignored) {
				thread.isInterrupted();
			}
		}

		log.trace("Shutdown");
	}

	private void init() {
		name = thread.getName();
		pausedName = name + " [Paused]";
	}

	JobHandle pollFirst() {
		if(localWorkQueue.isEmpty())
			return null;

		synchronized (localWorkQueue) {
			return localWorkQueue.pollFirst();
		}
	}

	JobHandle pollLast() {
		if(localWorkQueue.isEmpty())
			return null;

		synchronized (localWorkQueue) {
			return localWorkQueue.pollLast();
		}
	}

	private boolean acquireHandle() {
		handle = pollFirst();

		while (handle == null) {
			if (stealTargetIdx >= 0) {
				final Worker victim = jobSystem.workers[stealTargetIdx];

				int stealCount = max(1, victim.queueDepth.get() / jobSystem.workerCount);
				JobHandle stolenHandle;

				while (stealCount-- > 0 &&  (stolenHandle = victim.pollLast()) != null) {
					victim.queueDepth.decrementAndGet();
					if (handle == null) {
						handle = stolenHandle;
					} else {
						push(stolenHandle);
					}
				}
			}

			if (handle == null && !findNextStealTarget()) {
				parkedStamp.incrementAndGet();
				LockSupport.park(this);

				if (!jobSystem.active) {
					log.trace("Shutdown");
					return false;
				}

				handle = pollFirst();
			}

			if (!jobSystem.active) {
				log.trace("Shutdown");
				return false;
			}
		}

		queueDepth.decrementAndGet();
		return true;
	}

	private void processHandle() throws InterruptedException {
		try {
			workerHandleCancel();

			if (handle.item != null) {
				if (handle.setRunning(this)) {
					handle.item.onRun();
					handle.item.ranToCompletion.set(true);
				}
			}
		} catch (InterruptedException e) {
			log.debug("Interrupt Received whilst processing: {}", handle.hashCode());
		} catch (Throwable ex) {
			if (handle.item.wasCancelled()) {
				log.debug("Encountered an error whilst processing: {}", handle.hashCode(), ex);
			} else {
				log.warn("Encountered an error whilst processing: {}", handle.hashCode(), ex);
			}

			handle.item.encounteredError.set(true);
			handle.cancel(false);
		} finally {
			if (handle.item != null && handle.item.wasCancelled.get())
				handle.item.onCancel();

			handle.setCompleted();
			handle.worker = null;
			handle = null;
		}
	}

	void workerHandleCancel() throws InterruptedException {
		if (handle.isCancelled()) {
			if (VALIDATE) log.debug("Handle {} has been cancelled, interrupting to exit execution", handle);
			throw new InterruptedException();
		}
	}

	void printState() {
		log.debug("Worker {} is {}", thread.getName(), handle == null ? "idle" : "running:\n" + getThreadStackTrace(thread));
	}
}
