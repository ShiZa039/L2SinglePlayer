package org.l2jmobius.gameserver.aibots;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * Core 28.11 harness: chat-lane background jobs (life.ini ChatLaneJobs) against a fake llama-server (tools\llm_lane_test\fake_llm.py)
 * on the chat and life ports run.ps1 found (never 8080 / 8081). Owner quiz 14.12 evening: the second slot of the chat model - with
 * 2 slots (GET /props total_slots) and life.ini ParallelJobs a job runs at once beside the chat, a player's line does not abort it,
 * one at a time; with 1 slot, ParallelJobs false or a failed /props - the old behaviour (waits, aborted). Also the pure rules of
 * AiLlmSlots and AiLife.needsTurn, and the text of llm\run_4b.bat / start_llm.bat. Arguments: chat port, life port, project folder.
 */
public final class ChatLaneJobsTest
{
	private static final HttpClient HTTP = HttpClient.newHttpClient();
	private static final String SCHEMA = "{\"type\":\"object\"}";
	private static int ok;
	private static int fail;
	private static int chatPort;
	private static int lifePort;

	private static void check(String name, boolean cond)
	{
		if (cond)
		{
			ok++;
			System.out.println("OK   " + name);
		}
		else
		{
			fail++;
			System.out.println("FAIL " + name);
		}
	}

	private static String get(String path) throws Exception
	{
		return HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + chatPort + path)).build(), HttpResponse.BodyHandlers.ofString()).body();
	}

	/** The generations the fake saw: [port, start, end (0 - running), user, aborted]. */
	private static List<List<?>> spans() throws Exception
	{
		final List<List<?>> out = new ArrayList<>();
		for (Object o : (List<?>) AiData.parseJson(get("/spans")))
		{
			out.add((List<?>) o);
		}
		return out;
	}

	private static List<List<?>> spansOf(String user) throws Exception
	{
		final List<List<?>> out = new ArrayList<>();
		for (List<?> s : spans())
		{
			if (String.valueOf(s.get(3)).startsWith(user))
			{
				out.add(s);
			}
		}
		return out;
	}

	private static int port(List<?> span)
	{
		return ((Number) span.get(0)).intValue();
	}

	private static double start(List<?> span)
	{
		return ((Number) span.get(1)).doubleValue();
	}

	private static double end(List<?> span)
	{
		return ((Number) span.get(2)).doubleValue();
	}

	private static boolean aborted(List<?> span)
	{
		return Boolean.TRUE.equals(span.get(4));
	}

	private static boolean overlap(List<?> a, List<?> b)
	{
		return (start(a) < end(b)) && (start(b) < end(a));
	}

	private static int mostOnChat() throws Exception
	{
		final Map<?, ?> m = (Map<?, ?>) ((Map<?, ?>) AiData.parseJson(get("/active"))).get("most");
		return ((Number) m.get(String.valueOf(chatPort))).intValue();
	}

	private static Object waitJob(AiLlm llm, String bot, String what, String user) throws Exception
	{
		final CountDownLatch latch = new CountDownLatch(1);
		final AtomicReference<Object> res = new AtomicReference<>();
		final boolean queued = llm.requestJson(bot, what, "sys", user, SCHEMA, 0.3, 50, json ->
		{
			res.set(json);
			latch.countDown();
		});
		if (!queued)
		{
			return "REFUSED";
		}
		latch.await(20, TimeUnit.SECONDS);
		return res.get();
	}

	/** A fresh AiLlm that has heard the chat server's /props once. */
	private static AiLlm fresh() throws Exception
	{
		final AiLlm llm = new AiLlm();
		for (int i = 0; (i < 100) && !llm.chatSlotsKnown(); i++)
		{
			llm.chatSlots();
			Thread.sleep(50);
		}
		return llm;
	}

	public static void main(String[] args) throws Exception
	{
		chatPort = Integer.parseInt(args[0]);
		lifePort = Integer.parseInt(args[1]);
		final Path project = Path.of(args[2]);
		final String chatUrl = "http://127.0.0.1:" + chatPort;
		final String lifeUrl = "http://127.0.0.1:" + lifePort;

		pureRules();

		// An old life.ini without the new keys: readConfig appends them with their comments; quiet 2 s for the test.
		final Path ini = Path.of("data", "aibots", "life.ini");
		Files.createDirectories(ini.getParent());
		Files.writeString(ini, "ChatUrl = " + chatUrl + "\r\nLifeUrl = " + lifeUrl + "\r\nOnlyWhenIdle = true\r\n", StandardCharsets.UTF_8);
		final var read = AiLife.class.getDeclaredMethod("readConfig");
		read.setAccessible(true);
		read.invoke(null);
		final String text = Files.readString(ini, StandardCharsets.UTF_8);
		check("appendMissing adds ChatLaneJobs with its comment", text.contains("ChatLaneJobs = DEATH ANALYSIS, MEMORY") && text.contains("Core 28.11"));
		check("appendMissing adds ChatJobsPerMinute and ChatJobQuietSeconds", text.contains("ChatJobsPerMinute = 3") && text.contains("ChatJobQuietSeconds = 60"));
		check("appendMissing adds ParallelJobs = true with its comment (owner quiz 14.12 evening, slots_4b.txt)", text.contains("ParallelJobs = true") && text.contains("14.12 evening") && text.contains("slots_4b.txt"));
		check("ParallelJobs by default: true", AiLife.parallelJobs());
		Files.writeString(ini, text.replace("ChatJobQuietSeconds = 60", "ChatJobQuietSeconds = 2"), StandardCharsets.UTF_8);
		read.invoke(null);
		check("quiet read from life.ini = 2 s", AiLife.chatJobQuietMs() == 2000);
		check("chat url read from life.ini", AiLife.chatUrl().equals(chatUrl));

		check("DEATH ANALYSIS on chat", AiLife.onChatLane("DEATH ANALYSIS"));
		check("MEMORY of talk with X on chat", AiLife.onChatLane("MEMORY of talk with Arix"));
		check("LEGEND stays on 8B", !AiLife.onChatLane("LEGEND"));
		check("CHRONICLE stays on 8B", !AiLife.onChatLane("CHRONICLE chapter (12 events)"));
		check("needsTurn: MEMORY (ChatLaneJobs) in the second slot - no turn", !AiLife.needsTurn("MEMORY", true, true) && !AiLife.needsTurn("MEMORY", false, true));
		check("needsTurn: MEMORY without the second slot - a turn (as before)", AiLife.needsTurn("MEMORY", true, false) && AiLife.needsTurn("MEMORY", false, false));
		check("needsTurn: BIO on the shared lane - a turn with or without the second slot", AiLife.needsTurn("BIO", true, true) && AiLife.needsTurn("BIO", true, false));
		check("needsTurn: BIO with the 8B up - no turn", !AiLife.needsTurn("BIO", false, true) && !AiLife.needsTurn("BIO", false, false));

		oneSlot();
		parallelOff();
		parallelOn();
		propsFailures();
		texts(project);

		System.out.println(fail == 0 ? "LLM LANE TEST ALL OK (" + ok + ")" : ("LLM LANE TEST FAILED: " + fail + " of " + (ok + fail)));
		System.exit(fail == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- pure rules (no clock, no server)

	private static void pureRules()
	{
		final long r = AiLlmSlots.REFRESH_MS;
		final long t = AiLlmSlots.RETRY_MS;
		check("REFRESH 5 min, RETRY 30 s", (r == 300_000L) && (t == 30_000L));
		check("due: never asked - yes", AiLlmSlots.due(1_000, 0, false, false));
		check("due: an answer younger than 5 min - no", !AiLlmSlots.due(1_000 + r - 1, 1_000, false, false));
		check("due: an answer of 5 min - yes", AiLlmSlots.due(1_000 + r, 1_000, false, false));
		check("due: a failure younger than 30 s - no", !AiLlmSlots.due(1_000 + t - 1, 1_000, true, false));
		check("due: a failure of 30 s - yes", AiLlmSlots.due(1_000 + t, 1_000, true, false));
		check("due: another ChatUrl - at once", AiLlmSlots.due(1_001, 1_000, false, true));
		check("parse: total_slots 2", AiLlmSlots.parse("{\"default_generation_settings\":{\"n_ctx\":8192},\"total_slots\":2}") == 2);
		check("parse: total_slots with spaces", AiLlmSlots.parse("{ \"total_slots\" : 3 }") == 3);
		check("parse: no field - 1", AiLlmSlots.parse("{\"n_ctx\":8192}") == 1);
		check("parse: no body - 1", AiLlmSlots.parse(null) == 1);
		check("parse: total_slots 0 - 1", AiLlmSlots.parse("{\"total_slots\":0}") == 1);
		check("parse: not a number - 1", AiLlmSlots.parse("{\"total_slots\":\"two\"}") == 1);
		check("parallel: 2 slots and ParallelJobs - yes", AiLlmSlots.parallel(2, true) && AiLlmSlots.parallel(4, true));
		check("parallel: 1 slot - no", !AiLlmSlots.parallel(1, true));
		check("parallel: ParallelJobs false - no", !AiLlmSlots.parallel(2, false));
		check("jobMayStart: second slot - while the chat is busy and inside the quiet", AiLlmSlots.jobMayStart(true, true, 0, true, 5_000, 0, 3));
		check("jobMayStart: second slot - still one at a time", !AiLlmSlots.jobMayStart(true, true, 1, false, 0, 0, 3));
		check("jobMayStart: second slot - still ChatJobsPerMinute", !AiLlmSlots.jobMayStart(true, true, 0, false, 0, 3, 3) && AiLlmSlots.jobMayStart(true, true, 0, false, 0, 2, 3));
		check("jobMayStart: second slot - not with the chat model down", !AiLlmSlots.jobMayStart(true, false, 0, false, 0, 0, 3));
		check("jobMayStart: one slot - not while the chat lane is busy", !AiLlmSlots.jobMayStart(false, true, 0, true, 0, 0, 3));
		check("jobMayStart: one slot - not inside the quiet", !AiLlmSlots.jobMayStart(false, true, 0, false, 1, 0, 3));
		check("jobMayStart: one slot - on an idle quiet lane", AiLlmSlots.jobMayStart(false, true, 0, false, 0, 0, 3));
		check("jobMayStart: one slot - one at a time", !AiLlmSlots.jobMayStart(false, true, 1, false, 0, 0, 3));
	}

	// ---------------------------------------------------------------- one slot: the old behaviour (Core 28.11)

	private static void oneSlot() throws Exception
	{
		get("/mode?slots=1&props=ok");
		final AiLlm llm = fresh();
		check("1 slot: /props heard, 1 slot, no second slot", llm.chatSlotsKnown() && (llm.chatSlots() == 1) && !llm.parallelJobs());
		check("life server seen up", llm.lifeServerUp());
		check("chat job may start on an idle lane", llm.chatJobMayStart());

		// One at a time: the second is refused while the first runs.
		final CountDownLatch first = new CountDownLatch(1);
		final boolean q1 = llm.requestJson("A", "DEATH ANALYSIS", "sys", "user A death", SCHEMA, 0.3, 50, json -> first.countDown());
		Thread.sleep(200);
		final boolean q2 = llm.requestJson("B", "DEATH ANALYSIS", "sys", "user B death", SCHEMA, 0.3, 50, json ->
		{
		});
		check("first chat job queued", q1);
		check("second chat job refused while one runs", !q2);
		check("lifeBusy (8B queue) does not see the chat job", !llm.lifeBusy());
		// The 8B lane works in parallel.
		final Object legend = waitJob(llm, "C", "LEGEND", "user C LEGEND");
		first.await(20, TimeUnit.SECONDS);
		check("LEGEND answered on the 8B lane", (legend != null) && !"REFUSED".equals(legend));
		final List<List<?>> death = spansOf("user A death");
		check("death analysis went to the chat port", (death.size() == 1) && (port(death.get(0)) == chatPort));
		final List<List<?>> leg = spansOf("user C LEGEND");
		check("legend went to the life port", (leg.size() == 1) && (port(leg.get(0)) == lifePort));
		Thread.sleep(300);
		check("laneText shows 0 on chat after the job and 1 chat slot", llm.laneText().contains("background on chat 0") && llm.laneText().contains("chat slots 1") && !llm.laneText().contains("second slot"));

		// Limit a minute: 1 used, 2 more pass, the 4th is refused.
		check("2nd in the minute passes", waitJob(llm, "D", "DEATH ANALYSIS", "user D death") != null);
		Thread.sleep(200);
		check("3rd in the minute passes", waitJob(llm, "E", "MEMORY of talk with D", "user E memory") != null);
		Thread.sleep(200);
		check("4th in the minute refused (ChatJobsPerMinute 3)", "REFUSED".equals(waitJob(llm, "F", "DEATH ANALYSIS", "user F death")));

		// A fresh AiLlm: quiet after a player's line, then the player aborts a running job and it waits out the quiet.
		preempted(fresh(), "1 slot", "user G preempted");
	}

	/** The old way: no job during and right after a player's line; a player's line aborts a running job, it runs again after the quiet. */
	private static void preempted(AiLlm llm2, String how, String user) throws Exception
	{
		final CountDownLatch player = new CountDownLatch(1);
		llm2.requestPlayerJson("P", "PLAYER LINE", "sys", "user player line", SCHEMA, 0.3, 50, json -> player.countDown());
		check(how + ": no chat job during a player's line", !llm2.chatJobMayStart());
		player.await(20, TimeUnit.SECONDS);
		check(how + ": still quiet right after the player's answer", !llm2.chatJobMayStart());
		Thread.sleep(2300);
		check(how + ": quiet over after ChatJobQuietSeconds", llm2.chatJobMayStart());

		final CountDownLatch bg = new CountDownLatch(1);
		final long[] bgDone = new long[1];
		check(how + ": chat job queued", llm2.requestJson("G", "DEATH ANALYSIS", "sys", user, SCHEMA, 0.3, 50, json ->
		{
			bgDone[0] = System.currentTimeMillis();
			bg.countDown();
		}));
		Thread.sleep(500);
		final long playerAt = System.currentTimeMillis();
		final CountDownLatch player2 = new CountDownLatch(1);
		final long[] playerDone = new long[1];
		llm2.requestPlayerJson("P", "PLAYER LINE", "sys", "user player two", SCHEMA, 0.3, 50, json ->
		{
			playerDone[0] = System.currentTimeMillis();
			player2.countDown();
		});
		player2.await(20, TimeUnit.SECONDS);
		bg.await(20, TimeUnit.SECONDS);
		final long playerMs = playerDone[0] - playerAt;
		System.out.println("     " + how + ": player answer " + playerMs + " ms (fake model 1500 ms), background done " + (bgDone[0] - playerAt) + " ms after the player's line");
		check(how + ": player's line not held by the running job (< 2.2 s)", playerMs < 2200);
		check(how + ": aborted job ran again only after the quiet (>= 2 s)", (bgDone[0] - playerAt) >= 2000);
		final List<List<?>> runs = spansOf(user);
		check(how + ": the aborted run is marked on the fake server, then run again", (runs.size() >= 2) && aborted(runs.get(0)) && !aborted(runs.get(runs.size() - 1)));
	}

	// ---------------------------------------------------------------- 2 slots, ParallelJobs false: the old behaviour

	private static void parallelOff() throws Exception
	{
		check("ParallelJobs false written by the settings path", AiLife.setValue("ParallelJobs", "false") && !AiLife.parallelJobs());
		get("/mode?slots=2&props=ok");
		final AiLlm llm = fresh();
		check("ParallelJobs false: 2 slots heard, no second slot", (llm.chatSlots() == 2) && !llm.parallelJobs());
		preempted(llm, "ParallelJobs false", "user K preempted");
	}

	// ---------------------------------------------------------------- 2 slots, ParallelJobs true: the second slot

	private static void parallelOn() throws Exception
	{
		check("ParallelJobs true written by the settings path", AiLife.setValue("ParallelJobs", "true") && AiLife.parallelJobs());
		get("/mode?slots=2&props=ok");
		final AiLlm llm = fresh();
		check("second slot: 2 slots heard, parallel on", (llm.chatSlots() == 2) && llm.parallelJobs());
		check("second slot: laneText tells it", llm.laneText().contains("chat slots 2 (background in the second slot)"));
		get("/reset");

		// A player's line just answered: the quiet runs. Then another one keeps the chat lane busy.
		final CountDownLatch p0 = new CountDownLatch(1);
		llm.requestPlayerJson("P", "PLAYER LINE", "sys", "user player zero", SCHEMA, 0.3, 50, json -> p0.countDown());
		p0.await(20, TimeUnit.SECONDS);
		final long p1At = System.currentTimeMillis();
		final CountDownLatch p1 = new CountDownLatch(1);
		final long[] p1Done = new long[1];
		llm.requestPlayerJson("P", "PLAYER LINE", "sys", "user player one", SCHEMA, 0.3, 50, json ->
		{
			p1Done[0] = System.currentTimeMillis();
			p1.countDown();
		});
		Thread.sleep(100);
		check("second slot: a job may start while the chat is busy and inside the quiet", llm.chatJobMayStart());
		final long bgAt = System.currentTimeMillis();
		final CountDownLatch bg = new CountDownLatch(1);
		final long[] bgDone = new long[1];
		final AtomicReference<Object> bgJson = new AtomicReference<>();
		check("second slot: the job queued", llm.requestJson("H", "DEATH ANALYSIS", "sys", "user bg H slot2", SCHEMA, 0.3, 50, json ->
		{
			bgJson.set(json);
			bgDone[0] = System.currentTimeMillis();
			bg.countDown();
		}));
		check("second slot: a second job refused while one runs", !llm.requestJson("I", "DEATH ANALYSIS", "sys", "user bg I second", SCHEMA, 0.3, 50, json ->
		{
		}));
		check("second slot: chatJobMayStart false while the job runs", !llm.chatJobMayStart());
		Thread.sleep(300);
		// In the old way this line aborts the running background job.
		final CountDownLatch p2 = new CountDownLatch(1);
		final AtomicReference<Object> p2Json = new AtomicReference<>();
		llm.requestPlayerJson("P", "PLAYER LINE", "sys", "user player two", SCHEMA, 0.3, 50, json ->
		{
			p2Json.set(json);
			p2.countDown();
		});
		bg.await(20, TimeUnit.SECONDS);
		p1.await(20, TimeUnit.SECONDS);
		p2.await(20, TimeUnit.SECONDS);
		final long bgMs = bgDone[0] - bgAt;
		System.out.println("     second slot: background done " + bgMs + " ms after it was asked (fake model 1500 ms), player one " + (p1Done[0] - p1At) + " ms");
		check("second slot: the job answered", bgJson.get() != null);
		check("second slot: it did not wait for the quiet nor ran again (< 3 s)", bgMs < 3000);
		final List<List<?>> h = spansOf("user bg H slot2");
		check("second slot: one run on the chat port, not aborted by the player's line", (h.size() == 1) && (port(h.get(0)) == chatPort) && !aborted(h.get(0)));
		final List<List<?>> one = spansOf("user player one");
		check("second slot: the job ran beside the player's line (overlap)", (h.size() == 1) && (one.size() == 1) && overlap(h.get(0), one.get(0)));
		check("second slot: two generations at once on the chat server", mostOnChat() >= 2);
		check("second slot: the player's lines answered", (p2Json.get() != null) && ((p1Done[0] - p1At) < 2200));
		check("second slot: no job in the 8B queue", !llm.lifeBusy());

		// One at a time even when two ask at the same moment (a bot's death analysis and the life tick).
		Thread.sleep(200);
		final CountDownLatch gate = new CountDownLatch(1);
		final AtomicInteger accepted = new AtomicInteger();
		final CountDownLatch raceDone = new CountDownLatch(1);
		final List<Thread> racers = new ArrayList<>();
		for (int i = 1; i <= 2; i++)
		{
			final int n = i;
			final Thread th = new Thread(() ->
			{
				try
				{
					gate.await();
					if (llm.requestJson("R" + n, "DEATH ANALYSIS", "sys", "user bg race " + n, SCHEMA, 0.3, 50, json -> raceDone.countDown()))
					{
						accepted.incrementAndGet();
					}
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
				}
			});
			th.start();
			racers.add(th);
		}
		gate.countDown();
		for (Thread th : racers)
		{
			th.join();
		}
		check("second slot: two at the same moment - one accepted", accepted.get() == 1);
		raceDone.await(20, TimeUnit.SECONDS);
		Thread.sleep(200);
		// Limit a minute: H and the race winner used 2, the 3rd passes, the 4th is refused.
		check("second slot: 3rd in the minute passes", waitJob(llm, "S", "MEMORY of talk with H", "user bg memory third") != null);
		Thread.sleep(200);
		check("second slot: 4th in the minute refused (ChatJobsPerMinute 3)", "REFUSED".equals(waitJob(llm, "T", "DEATH ANALYSIS", "user bg fourth")));
		final List<List<?>> bgs = spansOf("user bg");
		boolean apart = !bgs.isEmpty();
		for (int i = 0; i < bgs.size(); i++)
		{
			for (int j = i + 1; j < bgs.size(); j++)
			{
				apart &= !overlap(bgs.get(i), bgs.get(j));
			}
		}
		check("second slot: never two background jobs at once on the chat server (" + bgs.size() + " runs)", apart && (bgs.size() == 3));
	}

	// ---------------------------------------------------------------- /props fails: 1 slot

	private static void propsFailures() throws Exception
	{
		get("/mode?slots=2&props=error");
		final AiLlm llm = fresh();
		check("/props HTTP 500: known, 1 slot, no second slot", llm.chatSlotsKnown() && (llm.chatSlots() == 1) && !llm.parallelJobs());
		final CountDownLatch player = new CountDownLatch(1);
		llm.requestPlayerJson("P", "PLAYER LINE", "sys", "user player props", SCHEMA, 0.3, 50, json -> player.countDown());
		check("/props HTTP 500: no job during a player's line (the old way)", !llm.chatJobMayStart());
		player.await(20, TimeUnit.SECONDS);
		get("/mode?slots=2&props=ok");
		llm.recheckChatSlots();
		for (int i = 0; (i < 100) && (llm.chatSlots() != 2); i++)
		{
			Thread.sleep(50);
		}
		check("/props asked again after recheck (a lost connection): 2 slots", llm.chatSlots() == 2);
		// Review 14.12: between a lost connection and the next answer it counts as one slot (read the field - slots() would ask /props).
		llm.recheckChatSlots();
		final java.lang.reflect.Field slotsOf = AiLlm.class.getDeclaredField("_slots");
		slotsOf.setAccessible(true);
		final java.lang.reflect.Field countOf = AiLlmSlots.class.getDeclaredField("_slots");
		countOf.setAccessible(true);
		check("recheck: one slot until /props answers again (a server restarted with slots_4b.txt = 1)", countOf.getInt(slotsOf.get(llm)) == 1);
		for (int i = 0; (i < 100) && (llm.chatSlots() != 2); i++)
		{
			Thread.sleep(50);
		}
		check("recheck: 2 slots again after the answer", llm.chatSlots() == 2);
		get("/mode?slots=2&props=nofield");
		check("/props without total_slots: 1 slot", fresh().chatSlots() == 1);
		get("/mode?slots=1&props=ok");
	}

	// ---------------------------------------------------------------- llm\run_4b.bat, llm\start_llm.bat and the wiring by the text

	private static void texts(Path project) throws Exception
	{
		final byte[] run = Files.readAllBytes(project.resolve("llm").resolve("run_4b.bat"));
		// Line ends: the repo keeps LF, a checkout may have CRLF (.gitattributes) - read as one kind, only no mixing in one file.
		final String bat = new String(run, StandardCharsets.US_ASCII).replace("\r\n", "\n");
		check("run_4b.bat: ASCII only", ascii(run));
		check("run_4b.bat: one kind of line ends", oneKind(run));
		check("run_4b.bat: slots default 2", bat.contains("\nset SLOTS4=2\n"));
		check("run_4b.bat: slots read from slots_4b.txt", bat.contains("if exist \"%~dp0slots_4b.txt\" set /p SLOTS4=<\"%~dp0slots_4b.txt\""));
		check("run_4b.bat: --kv-unified only with 2+ slots", bat.contains("\nset KVU4=\n") && bat.contains("if %SLOTS4% GEQ 2 set KVU4=--kv-unified"));
		check("run_4b.bat: -np %SLOTS4% %KVU4%, the same -c 8192, no -np 1", bat.contains("-c 8192 -np %SLOTS4% %KVU4% -fa on") && !bat.contains("-np 1 "));
		check("run_4b.bat: the echo line shows the slots", bat.contains("%SLOTS4% slots, prompt cache 2 GB"));
		final int readAt = bat.indexOf("set /p SLOTS4=");
		final int useAt = bat.indexOf("-np %SLOTS4%");
		check("run_4b.bat: slots read before the server starts", (readAt > 0) && (useAt > readAt) && (bat.indexOf("GEQ 2") > readAt) && (bat.indexOf("GEQ 2") < useAt));
		final byte[] start = Files.readAllBytes(project.resolve("llm").resolve("start_llm.bat"));
		check("start_llm.bat: ASCII, one kind of line ends, tells of slots_4b.txt", ascii(start) && oneKind(start) && new String(start, StandardCharsets.US_ASCII).contains("llm\\slots_4b.txt"));

		final Path src = project.resolve("src").resolve("aibots");
		final String slots = Files.readString(src.resolve("AiLlmSlots.java"), StandardCharsets.UTF_8);
		boolean jdkOnly = true;
		for (String line : slots.split("\r?\n"))
		{
			if (line.startsWith("import ") && !line.startsWith("import java."))
			{
				jdkOnly = false;
			}
		}
		check("AiLlmSlots: JDK imports only, no core call", jdkOnly && !slots.contains("org.l2jmobius.gameserver.model") && !slots.contains("ThreadPool"));
		final String llm = Files.readString(src.resolve("AiLlm.java"), StandardCharsets.UTF_8);
		check("AiLlm: chatJobMayStart goes through the pure rule", llm.contains("AiLlmSlots.jobMayStart(parallel, chatUp()") && llm.contains("return chatJobMayStart(parallelJobs());"));
		// Review 14.12: /props answers on another thread - the lane and the rule read the second slot once in requestJson.
		check("AiLlm.requestJson: the lane and the rule read the second slot once", llm.contains("final boolean parallel = chatJob && parallelJobs();") && llm.contains("if (!chatJobMayStart(parallel) || !_chatJobQueued.compareAndSet(0, 1))"));
		check("AiLlm: the second slot is a lane of its own thread", llm.contains("lane == Lane.PARALLEL ? _slotWorker") && llm.contains("\"AiLlm-slot2\""));
		check("AiLlm: the debug line marks the parallel slot", llm.contains("\" (parallel slot)\""));
		check("AiLlm: the place on the chat server is taken atomically", llm.contains("_chatJobQueued.compareAndSet(0, 1)"));
		final List<String> users = new ArrayList<>();
		try (Stream<Path> files = Files.list(src))
		{
			for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator)
			{
				if (Files.readString(f, StandardCharsets.UTF_8).contains("AiLife.parallelJobs()"))
				{
					users.add(f.getFileName().toString());
				}
			}
		}
		check("AiLife.parallelJobs: the only consumer is AiLlm " + users, users.equals(List.of("AiLlm.java")));
		check("AiConsole: ParallelJobs is a BOOL of the tab ai", (AiConsole.SETTINGS.get("ParallelJobs") == AiConsole.Kind.BOOL) && "ai".equals(AiConsole.TABS.get("ParallelJobs")));
		final String life = Files.readString(src.resolve("AiLife.java"), StandardCharsets.UTF_8);
		check("AiLife.readConfig: ParallelJobs into a local, the field written once after the file", life.contains("case \"paralleljobs\" -> parallelJobs = ") && (life.indexOf("_parallelJobs = parallelJobs;") > life.indexOf("case \"paralleljobs\"")));
	}

	private static boolean ascii(byte[] b)
	{
		for (byte x : b)
		{
			if ((x & 0x80) != 0)
			{
				return false;
			}
		}
		return true;
	}

	/** Every line ends the same way - all CRLF or all LF (a .bat with mixed ends is an edit gone wrong). */
	private static boolean oneKind(byte[] b)
	{
		int crlf = 0;
		int lf = 0;
		for (int i = 0; i < b.length; i++)
		{
			if (b[i] == '\n')
			{
				if ((i > 0) && (b[i - 1] == '\r'))
				{
					crlf++;
				}
				else
				{
					lf++;
				}
			}
		}
		return (crlf == 0) || (lf == 0);
	}
}
