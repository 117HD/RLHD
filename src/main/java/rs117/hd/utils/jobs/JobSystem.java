package rs117.hd.utils.jobs;

import com.google.inject.Injector;
import java.util.HashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Semaphore;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.client.callback.ClientThread;
import rs117.hd.HdPlugin;
import rs117.hd.config.CpuUsageLimit;
import rs117.hd.overlays.FrameTimer;

import static rs117.hd.HdPlugin.PROCESSOR_COUNT;
import static rs117.hd.utils.MathUtils.*;

@Slf4j
@Singleton
public final class JobSystem {
	public static final boolean VALIDATE = false;

	@Inject
	public Injector injector;

	@Inject
	public Client client;

	@Inject
	public ClientThread clientThread;

	@Inject
	public HdPlugin plugin;

	@Inject
	public FrameTimer frametimer;

	@Getter
	boolean active;

	private int workerCount;

	final ConcurrentLinkedDeque<JobHandle> workQueue = new ConcurrentLinkedDeque<>();
	private final ConcurrentLinkedDeque<ClientCallbackJob> clientCallbacks = new ConcurrentLinkedDeque<>();

	private final HashMap<Thread, Worker> threadToWorker = new HashMap<>();

	private boolean clientInvokeScheduled;

	Worker[] workers;
	Semaphore workerSemaphore;

	public void startUp(CpuUsageLimit cpuUsageLimit) {
		workerCount = max(1, ceil((PROCESSOR_COUNT - 1) * cpuUsageLimit.threadRatio));
		workers = new Worker[workerCount];
		workerSemaphore = new Semaphore(workerCount);
		active = true;

		for (int i = 0; i < workerCount; i++) {
			Worker worker = workers[i] = new Worker(this, i);
			worker.thread = new Thread(worker::run);
			worker.thread.setPriority(Thread.NORM_PRIORITY + 1);
			worker.thread.setName("117HD - Worker " + i);
			threadToWorker.put(worker.thread, worker);
		}

		Job.JOB_SYSTEM = this;
		JobHandle.JOB_SYSTEM = this;

		for (int i = 0; i < workerCount; i++)
			workers[i].thread.start();

		log.debug("Initialized JobSystem with {} workers", workerCount);
	}

	void signalWorkAvailable(int workCount) {
		int availPermits = workerSemaphore.availablePermits();
		if (availPermits >= workCount)
			return;
		workerSemaphore.release(min(workCount, workCount - availPermits));
	}

	public int getWorkQueueSize() {
		return workQueue.size();
	}

	boolean removeQueuedJob(JobHandle handle) {
		if (workQueue.remove(handle))
			return true;
		for (Worker worker : workers)
			if (worker.localWorkQueue.remove(handle))
				return true;
		// A dequeued job, including one in a worker's private stalled queue, belongs to that worker.
		return false;
	}

	private void cancelAllWork(ConcurrentLinkedDeque<JobHandle> queue) {
		JobHandle handle;
		while ((handle = queue.poll()) != null) {
			try {
				handle.cancel(false);
				handle.setCompleted();
			} catch (InterruptedException e) {
				log.warn("Interrupted while shutting down worker", e);
				throw new RuntimeException(e);
			}
		}
	}

	public void shutDown() {
		active = false;
		cancelAllWork(workQueue);

		for (Worker worker : workers) {
			cancelAllWork(worker.localWorkQueue);
			if (worker.handle != null) {
				try {
					worker.handle.cancel(true);
				} catch (InterruptedException e) {
					log.warn("Interrupted while shutting down worker", e);
					throw new RuntimeException(e);
				}
			}
			worker.thread.interrupt();
		}

		int workerShutdownCount = 0;
		for (Worker worker : workers) {
			if (!worker.thread.isAlive()) {
				workerShutdownCount++;
				continue;
			}

			try {
				worker.thread.join(1000);
			} catch (InterruptedException e) {
				log.warn("Interrupted while waiting for worker shutdown", e);
			}

			if (worker.thread.isAlive()) {
				log.warn("Worker {} didn't shutdown within a timely manner", worker.thread.getName());
				worker.printState();
			} else {
				workerShutdownCount++;
			}
		}

		if (workerShutdownCount == workerCount)
			log.debug("All workers shutdown successfully");

		threadToWorker.clear();
		workers = null;
	}

	public boolean isWorker() {
		return threadToWorker.containsKey(Thread.currentThread());
	}

	public boolean hasIdleWorkers() {
		for (Worker worker : workers) {
			if (!worker.inflight.get())
				return true;
		}
		return false;
	}

	public void printWorkersState() {
		log.debug("WorkQueue Size: {}", workQueue.size());
		for (Worker worker : workers)
			worker.printState();
	}

	void queue(Job item, boolean highPriority, Job... dependencies) {
		if (!item.executeAsync) {
			try {
				item.queued.set(true);
				item.onRun();
				item.ranToCompletion.set(true);
			} catch (Throwable ex) {
				if (item.wasCancelled()) {
					log.debug("Encountered an error whilst processing: {}", item.hashCode(), ex);
				} else {
					log.warn("Encountered an error whilst processing: {}", item.hashCode(), ex);
				}
			} finally {
				item.done.set(true);
			}
			return;
		}

		JobHandle newHandle = item.handle = JobHandle.obtain();
		newHandle.highPriority = highPriority;
		newHandle.item = item;

		boolean shouldQueue = true;
		for (Job dep : dependencies) {
			if (dep == null || dep.handle == null) continue;
			if (dep.handle.addDependant(newHandle)) {
				shouldQueue = false;
			}
		}

		item.queued.set(true);
		item.done.set(false);
		item.wasCancelled.set(false);
		item.encounteredError.set(false);
		item.ranToCompletion.set(false);

		if (shouldQueue) {
			newHandle.setInQueue();
			if (VALIDATE) log.debug("Handle [{}] Added to queue (Dep Count: {{}})", newHandle, dependencies);
			if (highPriority) {
				workQueue.addFirst(newHandle);
			} else {
				workQueue.addLast(newHandle);
			}
		}

		signalWorkAvailable(1);
	}

	void invokeClientCallback(Runnable callback) throws InterruptedException {
		if (client.isClientThread()) {
			callback.run();
			processPendingClientCallbacks();
			return;
		}

		final ClientCallbackJob clientCallback = ClientCallbackJob.current();
		clientCallback.callback = callback;

		clientCallbacks.add(clientCallback);

		if (!clientInvokeScheduled) {
			clientInvokeScheduled = true;
			clientThread.invoke(() -> {
				clientInvokeScheduled = false;
				processPendingClientCallbacks();
			});
		}

		try {
			clientCallback.semaphore.acquire();
		} catch (InterruptedException e) {
			clientCallbacks.remove(clientCallback);
			throw new InterruptedException();
		}
	}

	public void processPendingClientCallbacks() {
		int size = clientCallbacks.size();
		if (size == 0)
			return;

		ClientCallbackJob pair;
		while (size-- > 0 && (pair = clientCallbacks.poll()) != null) {
			try {
				pair.callback.run();
			} catch (Throwable ex) {
				log.warn("Encountered exception whilst processing client callback", ex);
			} finally {
				pair.semaphore.release();
			}
		}
	}
}
