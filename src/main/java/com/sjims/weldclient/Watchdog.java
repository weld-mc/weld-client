package com.sjims.weldclient;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stops client parts that take too long (Weld design client.md 8f, bug C1), on their workers' CPU time, so a GC
 * pause or a slow laptop's hitch isn't blamed on a part: a call over {@code callCpu}, or a part over
 * {@code secondCpu} in a second, is stopped; {@code init} and a part's first second get {@code warmup} times that
 * (the JVM interprets new classes before compiling them). A call still running after {@code callWall} of wall-clock
 * time is stopped whatever its CPU time. A part whose worker hasn't ended {@code abandonAfter} after being stopped
 * is given up on; after {@code MAX_ABANDONED}, all client code stays off until a restart.
 */
final class Watchdog {
	static final int MAX_ABANDONED = 2;
	private static final long MS = 1_000_000L, SECOND = 1_000_000_000L;

	record Limits(long callCpu, long secondCpu, long callWall, int warmup, long warmupTime, long abandonAfter) {
		static final Limits DEFAULT = new Limits(50 * MS, 200 * MS, 2 * SECOND, 10, SECOND, SECOND);
	}

	/** Where time comes from (a test gives its own). */
	interface Clock {
		/** A thread's CPU time in nanoseconds, or -1 if it can't be read. */
		long cpu(Thread t);

		long now();

		Clock SYSTEM = new Clock() {
			private final ThreadMXBean threads = ManagementFactory.getThreadMXBean();

			@Override
			public long cpu(Thread t) {
				return t == null || !t.isAlive() ? -1 : threads.getThreadCpuTime(t.threadId());
			}

			@Override
			public long now() {
				return System.nanoTime();
			}
		};
	}

	private static final class Watch {
		long call, callCpu, callStart, windowStart, windowCpu = -1;
	}

	private final Limits limits;
	private final Clock clock;
	private final Map<PartRunner, Watch> parts = new ConcurrentHashMap<>();
	private volatile int abandoned;
	private volatile boolean running;

	Watchdog(Limits limits, Clock clock) {
		this.limits = limits;
		this.clock = clock;
	}

	void add(PartRunner p) {
		parts.put(p, new Watch());
	}

	/** Whether so many parts were given up on that client code stays off until a restart. */
	boolean allOff() {
		return abandoned >= MAX_ABANDONED;
	}

	/** Checks every 10 ms on a daemon thread of its own, until {@link #close}. */
	void start() {
		running = true;
		Thread.ofPlatform().daemon().name("weld-client-watchdog").start(() -> {
			while (running) {
				check();
				try {
					Thread.sleep(10);
				} catch (InterruptedException e) {
					return;
				}
			}
		});
	}

	void close() {
		running = false;
	}

	/** One round (tests call it directly). */
	void check() {
		long now = clock.now();
		for (var entry : parts.entrySet()) {
			PartRunner p = entry.getKey();
			Watch w = entry.getValue();
			if (p.stopped()) {
				Thread worker = p.worker();
				if (worker == null || !worker.isAlive()) {
					parts.remove(p);
				} else if (now - p.stoppedAt() > limits.abandonAfter()) {
					parts.remove(p);
					abandoned++;
					WeldClient.LOG.error("{}'s client code didn't stop; giving up on it", p.mod());
				}
				continue;
			}
			long cpu = clock.cpu(p.worker());
			if (cpu < 0) {
				continue;
			}
			boolean warm = p.inInit() || now - p.startedAt() < limits.warmupTime();
			long factor = warm ? limits.warmup() : 1;
			long call = p.currentCall();
			if (call != 0) {
				if (call != w.call) {
					w.call = call;
					w.callCpu = cpu;
					w.callStart = now;
				} else if (cpu - w.callCpu > limits.callCpu() * factor || now - w.callStart > limits.callWall() * (p.inInit() ? limits.warmup() : 1)) {
					p.stop("it took too long");
					continue;
				}
			}
			if (w.windowCpu < 0 || now - w.windowStart >= SECOND) {
				w.windowStart = now;
				w.windowCpu = cpu;
			} else if (cpu - w.windowCpu > limits.secondCpu() * factor) {
				p.stop("it used too much of the game's time");
			}
		}
	}
}
