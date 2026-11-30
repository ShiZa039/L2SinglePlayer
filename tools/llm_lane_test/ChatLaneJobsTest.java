package org.l2jmobius.gameserver.aibots;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Core 28.11 harness: chat-lane background jobs (life.ini ChatLaneJobs) against a fake llama-server on :8080 / :8081. */
public final class ChatLaneJobsTest
{
	private static int ok;
	private static int fail;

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

	private static String hits() throws Exception
	{
		return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/hits")).build(), HttpResponse.BodyHandlers.ofString()).body();
	}

	private static Object waitJob(AiLlm llm, String bot, String what) throws Exception
	{
		final CountDownLatch latch = new CountDownLatch(1);
		final AtomicReference<Object> res = new AtomicReference<>();
		final boolean queued = llm.requestJson(bot, what, "sys", "user " + bot + " " + what, "{\"type\":\"object\"}", 0.3, 50, json ->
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

	public static void main(String[] args) throws Exception
	{
		// An old life.ini without the new keys: readConfig appends them with their comments; quiet 2 s for the test.
		final Path ini = Path.of("data", "aibots", "life.ini");
		Files.writeString(ini, "ChatUrl = http://127.0.0.1:8080\r\nLifeUrl = http://127.0.0.1:8081\r\nOnlyWhenIdle = true\r\n", StandardCharsets.UTF_8);
		final var read = AiLife.class.getDeclaredMethod("readConfig");
		read.setAccessible(true);
		read.invoke(null);
		final String text = Files.readString(ini, StandardCharsets.UTF_8);
		check("appendMissing adds ChatLaneJobs with its comment", text.contains("ChatLaneJobs = DEATH ANALYSIS, MEMORY") && text.contains("Core 28.11"));
		check("appendMissing adds ChatJobsPerMinute and ChatJobQuietSeconds", text.contains("ChatJobsPerMinute = 3") && text.contains("ChatJobQuietSeconds = 60"));
		Files.writeString(ini, text.replace("ChatJobQuietSeconds = 60", "ChatJobQuietSeconds = 2"), StandardCharsets.UTF_8);
		read.invoke(null);
		check("quiet read from life.ini = 2 s", AiLife.chatJobQuietMs() == 2000);

		check("DEATH ANALYSIS on chat", AiLife.onChatLane("DEATH ANALYSIS"));
		check("MEMORY of talk with X on chat", AiLife.onChatLane("MEMORY of talk with Arix"));
		check("LEGEND stays on 8B", !AiLife.onChatLane("LEGEND"));
		check("CHRONICLE stays on 8B", !AiLife.onChatLane("CHRONICLE chapter (12 events)"));

		final AiLlm llm = new AiLlm();
		check("life server seen up", llm.lifeServerUp());
		check("chat job may start on an idle lane", llm.chatJobMayStart());

		// One at a time: the second is refused while the first runs.
		final CountDownLatch first = new CountDownLatch(1);
		final boolean q1 = llm.requestJson("A", "DEATH ANALYSIS", "sys", "user A death", "{\"type\":\"object\"}", 0.3, 50, json -> first.countDown());
		Thread.sleep(200);
		final boolean q2 = llm.requestJson("B", "DEATH ANALYSIS", "sys", "user B death", "{\"type\":\"object\"}", 0.3, 50, json ->
		{
		});
		check("first chat job queued", q1);
		check("second chat job refused while one runs", !q2);
		check("lifeBusy (8B queue) does not see the chat job", !llm.lifeBusy());
		// The 8B lane works in parallel.
		final Object legend = waitJob(llm, "C", "LEGEND");
		first.await(20, TimeUnit.SECONDS);
		check("LEGEND answered on the 8B lane", (legend != null) && !"REFUSED".equals(legend));
		String h = hits();
		check("death analysis went to :8080", h.contains("user A death") && h.indexOf("user A death") < h.indexOf("\"8081\""));
		check("legend went to :8081", h.substring(h.indexOf("\"8081\"")).contains("user C LEGEND"));
		Thread.sleep(300);
		check("laneText shows 0 on chat after the job", llm.laneText().contains("background on chat 0"));

		// Limit a minute: 1 used, 2 more pass, the 4th is refused.
		check("2nd in the minute passes", waitJob(llm, "D", "DEATH ANALYSIS") != null);
		Thread.sleep(200);
		check("3rd in the minute passes", waitJob(llm, "E", "MEMORY of talk with D") != null);
		Thread.sleep(200);
		check("4th in the minute refused (ChatJobsPerMinute 3)", "REFUSED".equals(waitJob(llm, "F", "DEATH ANALYSIS")));

		// A fresh AiLlm: quiet after a player's line, then the player aborts a running job and it waits out the quiet.
		final AiLlm llm2 = new AiLlm();
		final CountDownLatch player = new CountDownLatch(1);
		llm2.requestPlayerJson("P", "PLAYER LINE", "sys", "user player line", "{\"type\":\"object\"}", 0.3, 50, json -> player.countDown());
		check("no chat job during a player's line", !llm2.chatJobMayStart());
		player.await(20, TimeUnit.SECONDS);
		check("still quiet right after the player's answer", !llm2.chatJobMayStart());
		Thread.sleep(2300);
		check("quiet over after ChatJobQuietSeconds", llm2.chatJobMayStart());

		final CountDownLatch bg = new CountDownLatch(1);
		final long[] bgDone = new long[1];
		check("chat job queued", llm2.requestJson("G", "DEATH ANALYSIS", "sys", "user G preempted", "{\"type\":\"object\"}", 0.3, 50, json ->
		{
			bgDone[0] = System.currentTimeMillis();
			bg.countDown();
		}));
		Thread.sleep(500);
		final long playerAt = System.currentTimeMillis();
		final CountDownLatch player2 = new CountDownLatch(1);
		final long[] playerDone = new long[1];
		llm2.requestPlayerJson("P", "PLAYER LINE", "sys", "user player two", "{\"type\":\"object\"}", 0.3, 50, json ->
		{
			playerDone[0] = System.currentTimeMillis();
			player2.countDown();
		});
		player2.await(20, TimeUnit.SECONDS);
		bg.await(20, TimeUnit.SECONDS);
		final long playerMs = playerDone[0] - playerAt;
		System.out.println("     player answer " + playerMs + " ms (fake model 1500 ms), background done " + (bgDone[0] - playerAt) + " ms after the player's line");
		check("player's line not held by the running job (< 2.2 s)", playerMs < 2200);
		check("aborted job ran again only after the quiet (>= 2 s)", (bgDone[0] - playerAt) >= 2000);
		h = hits();
		check("the aborted run is marked on the fake server", h.contains("ABORTED"));
		System.out.println(fail == 0 ? "ALL OK " + ok : ("FAILED " + fail + " of " + (ok + fail)));
		System.exit(fail == 0 ? 0 : 1);
	}
}
