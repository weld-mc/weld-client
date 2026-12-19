package com.sjims.weldclient;

import com.dylibso.chicory.runtime.ChicoryInterruptedException;
import com.dylibso.chicory.runtime.ExportFunction;
import com.dylibso.chicory.runtime.HostFunction;
import com.dylibso.chicory.runtime.ImportValues;
import com.dylibso.chicory.runtime.Instance;
import com.dylibso.chicory.runtime.Memory;
import com.dylibso.chicory.runtime.WasmFunctionHandle;
import com.dylibso.chicory.wasm.types.FunctionImport;
import com.dylibso.chicory.wasm.types.Import;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One mod's client part, running (Weld design client.md 8f, "Weld Client: running"): its own platform worker
 * thread (CPU time can't be read for a virtual one) instantiates it from its compiled code (instantiation runs the
 * data segments: never on the client thread, bug C11), runs {@code init}, then each queued event. The game side
 * ({@link ClientParts}, or a test) is its {@link Host}; the {@link Watchdog} stops it when it takes too long.
 *
 * <p>Key and screen changes are always queued (so a release is never missed); a tick is never queued twice;
 * messages are dropped once {@link #MAX_MESSAGES_WAITING} wait.
 */
class PartRunner { // not final: the watchdog's test stands one in
	static final int MAX_SETS_PER_EVENT = 8, MAX_MESSAGES_WAITING = 256, MAX_SENDS_PER_TICK = 16, MAX_LOGS_PER_SECOND = 20;
	static final int MAX_CHANNEL = 64, MAX_BODY = 32_767, MAX_LOG = 1024, MAX_NAME = 64, MAX_GROUPS = 8, MAX_TICK_EVERY = 1200;

	/** What a part does to the game, and what it asks of it (called on the part's worker). */
	interface Host {
		/** The number of the mod's key {@code name}, or -1 if it has none by that name. */
		int key(String mod, String name);

		/** The number of the mod's screen {@code name}, or -1. */
		int screen(String mod, String name);

		boolean sprite(String id);

		boolean item(String id);

		/** An item's registry number, or null. */
		Integer itemNumber(String id);

		/** Replaces HUD group {@code group}. */
		void hud(PartRunner part, int group, String anchor, int x, int y, List<GuestAbi.Draw> elements);

		/** Replaces what the part draws over its screen's opening number {@code opening}. */
		void screen(PartRunner part, long opening, List<GuestAbi.Draw> elements);

		void send(PartRunner part, String channel, byte[] data);

		void log(PartRunner part, String line);

		/** The part was switched off (once): its drawings go, the player and the server are told. */
		void stopped(PartRunner part, String reason);
	}

	sealed interface Event permits Key, Screen, Tick, Message {}

	record Key(int key, boolean pressed) implements Event {}

	record Screen(int screen, boolean open) implements Event {}

	record Tick() implements Event {}

	record Message(String channel, byte[] data) implements Event {}

	private final CodeCheck.Part part;
	private final Host host;
	private final LinkedBlockingQueue<Event> queue = new LinkedBlockingQueue<>();
	private final AtomicBoolean tickPending = new AtomicBoolean();
	private final AtomicInteger messagesWaiting = new AtomicInteger();
	private final AtomicInteger messagesDropped = new AtomicInteger();
	private final AtomicInteger sendsThisTick = new AtomicInteger();
	private final AtomicBoolean stopped = new AtomicBoolean();
	private final Set<Integer> keys = ConcurrentHashMap.newKeySet();
	private final Set<Integer> screens = ConcurrentHashMap.newKeySet();

	private volatile GuestAbi.Player player = GuestAbi.Player.NONE;
	private volatile int tickEvery;
	private volatile Thread worker;
	private volatile String stopReason;
	private volatile long stoppedAt;
	/** The call running now, by number (0 between calls), and whether it's {@code init}: the watchdog reads them. */
	private volatile long currentCall;
	private volatile boolean inInit;
	private final long startedAt = System.nanoTime();

	// The worker's own.
	private Memory memory;
	private long calls;
	private int setsThisEvent;
	private long screenOpening;
	private long logSecond;
	private int logsThisSecond;

	PartRunner(CodeCheck.Part part, Host host) {
		this.part = part;
		this.host = host;
	}

	String mod() {
		return part.code().mod();
	}

	String name() {
		return part.code().name();
	}

	/** Starts the worker: instantiate, {@code init}, then events. */
	void start() {
		worker = Thread.ofPlatform().daemon().name("weld-client-part-" + mod()).start(this::run);
	}

	Thread worker() {
		return worker;
	}

	long startedAt() {
		return startedAt;
	}

	long currentCall() {
		return currentCall;
	}

	boolean inInit() {
		return inInit;
	}

	boolean stopped() {
		return stopped.get();
	}

	String stopReason() {
		return stopReason;
	}

	long stoppedAt() {
		return stoppedAt;
	}

	/** The part's keys and screens, as it subscribed to them. */
	boolean wantsKey(int key) {
		return keys.contains(key);
	}

	boolean wantsScreen(int screen) {
		return screens.contains(screen);
	}

	/** From the client tick: the player's new snapshot. */
	void setPlayer(GuestAbi.Player p) {
		player = p;
	}

	/** From the client tick: a new tick begins (sends are counted per tick), and {@code on-tick} if it's due. */
	void tick(long gameTick) {
		sendsThisTick.set(0);
		int every = tickEvery;
		if (every > 0 && gameTick % every == 0 && tickPending.compareAndSet(false, true)) {
			queue.add(new Tick());
		}
	}

	void queue(Event e) {
		if (stopped.get()) {
			return;
		}
		if (e instanceof Message) {
			if (messagesWaiting.incrementAndGet() > MAX_MESSAGES_WAITING) {
				messagesWaiting.decrementAndGet();
				messagesDropped.incrementAndGet();
				return;
			}
		}
		queue.add(e);
	}

	/** Messages dropped since the last call (logged by the game side, once a second at most). */
	int takeDropped() {
		return messagesDropped.getAndSet(0);
	}

	/**
	 * Switches the part off (once): the reason is kept, the host told, the worker interrupted (compiled code stops
	 * within a millisecond; one that doesn't is the watchdog's to give up on).
	 */
	void stop(String reason) {
		if (!stopped.compareAndSet(false, true)) {
			return;
		}
		stopReason = reason;
		stoppedAt = System.nanoTime();
		Thread w = worker;
		if (w != null) {
			w.interrupt();
		}
		host.stopped(this, reason);
	}

	/** The connection ended: the part ends with it, quietly. */
	void end() {
		if (stopped.compareAndSet(false, true)) {
			stopReason = null;
			stoppedAt = System.nanoTime();
			Thread w = worker;
			if (w != null) {
				w.interrupt();
			}
		}
	}

	private void run() {
		ExportFunction onKey, onScreen, onTick, onMessage;
		try {
			inInit = true;
			Instance instance = Instance.builder(part.module()).withMachineFactory(part.machine()).withImportValues(imports()).withStart(false).build();
			memory = instance.memory();
			onKey = instance.export("on-key");
			onScreen = instance.export("on-screen");
			onTick = instance.export("on-tick");
			onMessage = instance.export("on-message");
			ExportFunction realloc = instance.export("cabi_realloc");
			call(instance.export("init"));
			inInit = false;
			while (!stopped.get()) {
				Event e = queue.take();
				switch (e) {
					case Key k -> call(onKey, k.key(), k.pressed() ? 1 : 0);
					case Screen s -> {
						if (s.open()) {
							screenOpening++;
						}
						call(onScreen, s.screen(), s.open() ? 1 : 0);
					}
					case Tick t -> {
						tickPending.set(false);
						call(onTick);
					}
					case Message m -> {
						messagesWaiting.decrementAndGet();
						byte[] channel = m.channel().getBytes(java.nio.charset.StandardCharsets.UTF_8);
						long c = put(realloc, channel), d = put(realloc, m.data());
						call(onMessage, c, channel.length, d, m.data().length);
					}
				}
			}
		} catch (InterruptedException e) {
			// stopped
		} catch (Throwable t) {
			if (!stopped.get()) {
				stop(reason(t));
			}
		}
	}

	/**
	 * Copies {@code bytes} into the guest's memory, in a buffer its {@code cabi_realloc} hands out, for a call's
	 * string or list (bug C10: the buffer is checked to lie inside its memory before anything is written). An empty
	 * one isn't allocated: its pointer is 1, the alignment, as the canonical ABI's guests expect.
	 */
	private long put(ExportFunction realloc, byte[] bytes) {
		if (bytes.length == 0) {
			return 1;
		}
		long ptr = call(realloc, 0, 0, 1, bytes.length)[0] & 0xFFFF_FFFFL;
		long size = (long) memory.pages() * Memory.PAGE_SIZE;
		if (ptr == 0 || ptr + bytes.length > size) {
			throw new GuestAbi.Fault("cabi_realloc gave a buffer outside its memory (" + ptr + ", " + bytes.length + " bytes)");
		}
		memory.write((int) ptr, bytes);
		return ptr;
	}

	private long[] call(ExportFunction f, long... args) {
		// A stale interrupt never lands on the next call (bug C19): only a stopped part is interrupted, and it
		// makes no further calls.
		if (stopped.get()) {
			throw new ChicoryInterruptedException("stopped");
		}
		Thread.interrupted();
		setsThisEvent = 0;
		currentCall = ++calls;
		try {
			long[] out = f.apply(args);
			return out == null ? new long[0] : out;
		} finally {
			currentCall = 0;
		}
	}

	static String reason(Throwable t) {
		return switch (t) {
			case GuestAbi.Fault f -> "it handed Weld Client something wrong (" + f.getMessage() + ")";
			case ChicoryInterruptedException i -> "it took too long";
			case StackOverflowError s -> "it ran out of stack";
			case OutOfMemoryError o -> "it ran out of memory";
			default -> "it crashed (" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()) + ")";
		};
	}

	private void set() {
		if (++setsThisEvent > MAX_SETS_PER_EVENT) {
			throw new GuestAbi.Fault("more than " + MAX_SETS_PER_EVENT + " drawing changes in one event");
		}
	}

	private String name(long ptr, long len, String what) {
		return GuestAbi.string(memory, ptr, len, MAX_NAME, what);
	}

	private ImportValues imports() {
		List<com.dylibso.chicory.runtime.ImportFunction> functions = new ArrayList<>();
		var types = part.module().typeSection();
		for (int i = 0; i < part.module().importSection().importCount(); i++) {
			Import imp = part.module().importSection().getImport(i);
			functions.add(new HostFunction(imp.module(), imp.name(), types.getType(((FunctionImport) imp).typeIndex()), handle(imp.name())));
		}
		return ImportValues.builder().withFunctions(functions).build();
	}

	private WasmFunctionHandle handle(String function) {
		return switch (function) {
			case "player" -> (inst, a) -> {
				GuestAbi.writePlayer(memory, a[0], player);
				return null;
			};
			case "set-hud" -> (inst, a) -> {
				set();
				if (a[0] < 0 || a[0] >= MAX_GROUPS || a[1] < 0 || a[1] >= GuestAbi.ANCHORS.size()) {
					throw new GuestAbi.Fault("a HUD group or anchor out of range");
				}
				List<GuestAbi.Draw> list = GuestAbi.elements(memory, a[4], a[5], host::sprite, host::item);
				host.hud(this, (int) a[0], GuestAbi.ANCHORS.get((int) a[1]), (int) a[2], (int) a[3], list);
				return null;
			};
			case "set-screen" -> (inst, a) -> {
				set();
				host.screen(this, screenOpening, GuestAbi.elements(memory, a[0], a[1], host::sprite, host::item));
				return null;
			};
			case "send" -> (inst, a) -> {
				String channel = GuestAbi.string(memory, a[0], a[1], MAX_CHANNEL, "a channel's name");
				byte[] data = GuestAbi.bytes(memory, a[2], a[3], MAX_BODY, "a message");
				if (!ModMessages.validChannel(channel)) {
					throw new GuestAbi.Fault("\"" + channel + "\" is not a channel's name");
				}
				if (ModMessages.size(mod(), channel, data.length) > MAX_BODY) {
					throw new GuestAbi.Fault("a message over " + MAX_BODY + " bytes");
				}
				if (sendsThisTick.incrementAndGet() > MAX_SENDS_PER_TICK) {
					throw new GuestAbi.Fault("more than " + MAX_SENDS_PER_TICK + " messages in a tick");
				}
				host.send(this, channel, data);
				return null;
			};
			case "log" -> (inst, a) -> {
				String line = GuestAbi.string(memory, a[0], a[1], MAX_LOG, "a log line");
				long second = System.nanoTime() / 1_000_000_000L;
				if (second != logSecond) {
					logSecond = second;
					logsThisSecond = 0;
				}
				if (++logsThisSecond <= MAX_LOGS_PER_SECOND) {
					host.log(this, line);
				}
				return null;
			};
			case "subscribe-key" -> (inst, a) -> {
				String name = name(a[0], a[1], "a key's name");
				int key = host.key(mod(), name);
				if (key < 0) {
					throw new GuestAbi.Fault("no key named " + name);
				}
				keys.add(key);
				return new long[] {key};
			};
			case "subscribe-screen" -> (inst, a) -> {
				String name = name(a[0], a[1], "a screen's name");
				int screen = host.screen(mod(), name);
				if (screen < 0) {
					throw new GuestAbi.Fault("no screen named " + name);
				}
				screens.add(screen);
				return new long[] {screen};
			};
			case "tick-every" -> (inst, a) -> {
				if (a[0] < 0 || a[0] > MAX_TICK_EVERY) {
					throw new GuestAbi.Fault("a tick interval of " + a[0] + ", more than " + MAX_TICK_EVERY);
				}
				tickEvery = (int) a[0];
				return null;
			};
			case "item-number" -> (inst, a) -> {
				GuestAbi.writeOptionU32(memory, a[2], host.itemNumber(GuestAbi.string(memory, a[0], a[1], GuestAbi.MAX_ID, "an item's id")));
				return null;
			};
			default -> throw new IllegalArgumentException(function); // CodeCheck allows no other
		};
	}
}
