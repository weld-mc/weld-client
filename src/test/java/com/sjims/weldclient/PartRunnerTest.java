package com.sjims.weldclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Running client parts (Weld design client.md 8f-3; bugs C1, C2, C11, C15, C19). */
class PartRunnerTest {
	/** Records what a part does. */
	static class FakeHost implements PartRunner.Host {
		final List<String> hud = new CopyOnWriteArrayList<>();
		final List<String> logs = new CopyOnWriteArrayList<>();
		final AtomicReference<String> stopped = new AtomicReference<>();
		volatile List<GuestAbi.Draw> lastHud;

		@Override public int key(String mod, String name) { return name.equals("wave") ? 3 : -1; }
		@Override public int screen(String mod, String name) { return -1; }
		@Override public boolean sprite(String id) { return true; }
		@Override public boolean item(String id) { return true; }
		@Override public Integer itemNumber(String id) { return null; }
		@Override public void hud(PartRunner p, int group, String anchor, int x, int y, List<GuestAbi.Draw> elements) {
			lastHud = elements;
			hud.add(group + " " + anchor + " " + x + " " + y);
		}
		@Override public void screen(PartRunner p, long opening, List<GuestAbi.Draw> elements) {}
		@Override public void send(PartRunner p, String channel, byte[] data) {}
		@Override public void log(PartRunner p, String line) { logs.add(line); }
		@Override public void stopped(PartRunner p, String reason) { stopped.compareAndSet(null, reason); }
	}

	private static CodeCheck.Part part(String mod, byte[] wasm) throws Exception {
		var module = CodeCheck.check(mod, wasm);
		var code = new ContentList.Code(mod, mod, "1", "", BundleStore.sha256(wasm), wasm.length);
		return new CodeCheck.Part(code, module, CodeCheck.compile(mod, module, null));
	}

	private static byte[] hello() throws Exception {
		try (var in = PartRunnerTest.class.getResourceAsStream("/code/hello.wasm")) {
			return in.readAllBytes();
		}
	}

	// A hand-built client part: no imports, the exports main! makes, the given bodies for init and on-key.
	private static final int[] EMPTY = {0x00, 0x0b}, LOOP = {0x00, 0x03, 0x40, 0x0c, 0x00, 0x0b, 0x0b}, TRAP = {0x00, 0x00, 0x0b};

	private static void vec(ByteArrayOutputStream out, int count) {
		out.write(count);
	}

	private static void section(ByteArrayOutputStream out, int id, byte[] content) {
		out.write(id);
		out.write(content.length); // small sections only
		out.writeBytes(content);
	}

	private static void name(ByteArrayOutputStream out, String s) {
		byte[] b = s.getBytes(StandardCharsets.UTF_8);
		out.write(b.length);
		out.writeBytes(b);
	}

	static byte[] guest(int[] init, int[] onKey) {
		return guest(init, onKey, new int[] {0x00, 0x41, 0x00, 0x0b});
	}

	/** With {@code realloc} as {@code cabi_realloc}'s body. */
	static byte[] guest(int[] init, int[] onKey, int[] realloc) {
		ByteArrayOutputStream m = new ByteArrayOutputStream();
		m.writeBytes(new byte[] {0, 'a', 's', 'm', 1, 0, 0, 0});
		section(m, 1, new byte[] {0x04, 0x60, 0x00, 0x00, 0x60, 0x02, 0x7f, 0x7f, 0x00, 0x60, 0x04, 0x7f, 0x7f, 0x7f, 0x7f, 0x00,
			0x60, 0x04, 0x7f, 0x7f, 0x7f, 0x7f, 0x01, 0x7f});
		section(m, 3, new byte[] {0x06, 0, 1, 2, 1, 0, 3});
		section(m, 5, new byte[] {0x01, 0x01, 0x01, 0x01});
		ByteArrayOutputStream e = new ByteArrayOutputStream();
		vec(e, 7);
		name(e, "memory");
		e.write(0x02);
		e.write(0);
		String[] names = {"init", "on-key", "on-message", "on-screen", "on-tick", "cabi_realloc"};
		for (int i = 0; i < names.length; i++) {
			name(e, names[i]);
			e.write(0x00);
			e.write(i);
		}
		section(m, 7, e.toByteArray());
		ByteArrayOutputStream c = new ByteArrayOutputStream();
		vec(c, 6);
		for (int[] body : new int[][] {init, onKey, EMPTY, EMPTY, EMPTY, realloc}) {
			c.write(body.length);
			for (int b : body) {
				c.write(b);
			}
		}
		section(m, 10, c.toByteArray());
		return m.toByteArray();
	}

	private static void waitFor(java.util.function.BooleanSupplier done) throws InterruptedException {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (!done.getAsBoolean() && System.nanoTime() < end) {
			Thread.sleep(5);
		}
		assertTrue(done.getAsBoolean(), "timed out");
	}

	@Test
	void helloSubscribesItsKeyAndDrawsOnThePress() throws Exception {
		FakeHost host = new FakeHost();
		PartRunner p = new PartRunner(part("hello", hello()), host);
		p.start();
		waitFor(() -> p.wantsKey(3));
		p.queue(new PartRunner.Key(3, true));
		waitFor(() -> !host.hud.isEmpty());
		assertEquals(List.of("0 top_center 0 40"), host.hud);
		assertEquals(List.of(new GuestAbi.Text(0, 0, 0xFFFFFFFF, "waving")), host.lastHud);
		assertEquals(null, host.stopped.get());
		p.end();
	}

	@Test
	void messagesReachThePartAtTheSizeLimits() throws Exception {
		// Bug C10: strings and lists into the guest through its own cabi_realloc, at the limits.
		FakeHost host = new FakeHost();
		PartRunner p = new PartRunner(part("hello", hello()), host);
		p.start();
		int most = ModMessages.MAX_BODY - ModMessages.size("hello", "hello", 0);
		p.queue(new PartRunner.Message("hello", new byte[0]));
		p.queue(new PartRunner.Message("\uD83D\uDE00".repeat(ModMessages.MAX_CHANNEL), new byte[most])); // 64 emoji: 256 bytes, ignored
		p.queue(new PartRunner.Message("hello", new byte[most]));
		waitFor(() -> host.logs.size() == 2);
		assertEquals(List.of("the server said hello (0 bytes)", "the server said hello (" + most + " bytes)"), host.logs);
		assertEquals(null, host.stopped.get());
		p.end();
	}

	@Test
	void aBufferOutsideItsMemoryStopsThePart() throws Exception {
		// cabi_realloc answers 0, then the memory's last 6 bytes (65530: too few for 7).
		for (int[] realloc : new int[][] {{0x00, 0x41, 0x00, 0x0b}, {0x00, 0x41, 0xFA, 0xFF, 0x03, 0x0b}}) {
			FakeHost host = new FakeHost();
			PartRunner p = new PartRunner(part("liar", guest(EMPTY, EMPTY, realloc)), host);
			p.start();
			p.queue(new PartRunner.Message("channel", new byte[0]));
			waitFor(() -> host.stopped.get() != null);
			assertTrue(host.stopped.get().contains("cabi_realloc gave a buffer outside its memory"), host.stopped.get());
		}
	}

	@Test
	void messageBodiesReadBackAndBadOnesAreRefused() {
		byte[] b = ModMessages.body("example_gems", "polished", new byte[] {1, 2, 3});
		ModMessages.Message m = ModMessages.read(b);
		assertEquals("example_gems", m.mod());
		assertEquals("polished", m.channel());
		assertEquals(List.of((byte) 1, (byte) 2, (byte) 3), List.of(m.data()[0], m.data()[1], m.data()[2]));
		assertEquals(b.length, ModMessages.size("example_gems", "polished", 3));
		assertEquals(null, ModMessages.read(ModMessages.body("example_gems", "", new byte[0])), "an empty channel");
		assertEquals(null, ModMessages.read(ModMessages.body("Example Gems", "x", new byte[0])), "not a mod id");
		assertEquals(null, ModMessages.read(ModMessages.body("gems", "c".repeat(65), new byte[0])), "a channel too long");
		assertEquals(null, ModMessages.read(ModMessages.body("gems", "a\nb", new byte[0])), "a control character");
		assertEquals(null, ModMessages.read(ModMessages.body("gems", "x", new byte[ModMessages.MAX_BODY])), "over vanilla's limit");
		assertEquals(null, ModMessages.read(new byte[] {5, 'g'}), "cut short");
		assertEquals(null, ModMessages.read(new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0}), "a VarInt too long");
		assertEquals(null, ModMessages.read(new byte[] {4, 'g', 'e', 'm', 's', 2, (byte) 0xC3, 0x28}), "not UTF-8");
	}

	@Test
	void anUnknownKeyStopsThePartAtInit() throws Exception {
		FakeHost host = new FakeHost() {
			@Override public int key(String mod, String name) { return -1; }
		};
		PartRunner p = new PartRunner(part("hello", hello()), host);
		p.start();
		waitFor(() -> host.stopped.get() != null);
		assertTrue(host.stopped.get().contains("no key named wave"), host.stopped.get());
	}

	@Test
	void aTrapStopsThePartOnce() throws Exception {
		FakeHost host = new FakeHost();
		PartRunner p = new PartRunner(part("trap", guest(EMPTY, TRAP)), host);
		p.start();
		p.queue(new PartRunner.Key(0, true));
		p.queue(new PartRunner.Key(0, false));
		waitFor(() -> host.stopped.get() != null);
		assertTrue(host.stopped.get().startsWith("it crashed"), host.stopped.get());
		p.worker().join(2000);
		assertFalse(p.worker().isAlive());
	}

	@Test
	void aLoopingPartIsStoppedOnItsCpuTime() throws Exception {
		FakeHost host = new FakeHost();
		Watchdog dog = new Watchdog(new Watchdog.Limits(20_000_000L, 1_000_000_000L, 5_000_000_000L, 1, 0, 1_000_000_000L), Watchdog.Clock.SYSTEM);
		PartRunner p = new PartRunner(part("loop", guest(EMPTY, LOOP)), host);
		dog.add(p);
		p.start();
		dog.start();
		p.queue(new PartRunner.Key(0, true));
		waitFor(() -> host.stopped.get() != null);
		assertEquals("it took too long", host.stopped.get());
		p.worker().join(2000);
		assertFalse(p.worker().isAlive(), "compiled code stops when interrupted");
		dog.close();
		assertFalse(dog.allOff());
	}

	@Test
	void theWatchdogCountsCpuNotWallTimeAndWarmsUp() {
		long[] cpu = {0};
		long[] now = {0};
		Watchdog.Clock clock = new Watchdog.Clock() {
			@Override public long cpu(Thread t) { return cpu[0]; }
			@Override public long now() { return now[0]; }
		};
		FakeHost host = new FakeHost();
		// A part that isn't running a call: only its per-second budget applies.
		PartRunner idle = new PartRunner(null, host) {
			@Override long startedAt() { return -10_000_000_000L; }
			@Override Thread worker() { return Thread.currentThread(); }
		};
		Watchdog dog = new Watchdog(Watchdog.Limits.DEFAULT, clock);
		dog.add(idle);
		dog.check();
		now[0] = 900_000_000L; // most of a second of wall time, little CPU: fine
		cpu[0] = 100_000_000L;
		dog.check();
		assertNotNull(idle);
		assertEquals(null, host.stopped.get());
		now[0] = 950_000_000L;
		cpu[0] = 250_000_000L; // over 200 ms in the second
		dog.check();
		assertEquals("it used too much of the game's time", host.stopped.get());
	}
}
