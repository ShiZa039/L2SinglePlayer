/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * The slots of the chat llama-server (llm\run_4b.bat, llm\slots_4b.txt) and the rule of its second slot (owner quiz 14.12 evening).
 * No Mobius core API here (JDK and the module's AiDebugLog only).
 */
package org.l2jmobius.gameserver.aibots;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Owner quiz 14.12 evening ("the second slot of the same 4B"): the chat llama-server runs with two slots and one shared context memory,
 * so a background job of life.ini {@code ChatLaneJobs} (death analysis, memories of talks) runs beside the chat instead of waiting for
 * a free and quiet chat model. This class knows how many slots the chat server has - {@code GET <ChatUrl>/props}, field
 * {@code total_slots} - asked in the background on the first use, every {@link #REFRESH_MS} and {@link #RETRY_MS} after a failed
 * answer or a lost connection; an error or an answer without the field counts as one slot (the old behaviour). The rules are pure
 * functions without the system clock ({@link #due}, {@link #parse}, {@link #parallel}, {@link #jobMayStart}) for the harness
 * {@code tools\llm_lane_test}.
 */
final class AiLlmSlots
{
	private static final Logger LOGGER = Logger.getLogger(AiLlmSlots.class.getName());
	/** A known answer of /props is asked again this often (milliseconds, 5 min). */
	static final long REFRESH_MS = 300_000L;
	/** After a failed /props (no server, HTTP error) or a lost connection of a generation - asked again this soon (milliseconds). */
	static final long RETRY_MS = 30_000L;
	/** Seconds to wait for /props. */
	private static final int TIMEOUT_SECONDS = 2;
	private static final Pattern TOTAL_SLOTS = Pattern.compile("\"total_slots\"\\s*:\\s*(\\d+)");

	private final HttpClient _http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS)).build();
	/** One /props request at a time. */
	private final AtomicBoolean _asking = new AtomicBoolean();
	private volatile int _slots = 1;
	/** When the last answer (or failure) came; 0 - never asked or asked again on the next use. */
	private volatile long _checkedAt;
	private volatile boolean _failed;
	/** Has /props been answered (or failed) at least once? */
	private volatile boolean _known;
	/** The chat address the slots belong to (life.ini ChatUrl may change on //aibot reload). */
	private volatile String _url = "";

	/**
	 * Pure rule: is it time to ask /props again?
	 * @param now the current time (ms)
	 * @param checkedAt when the last answer came (0 - never)
	 * @param failed the last answer failed
	 * @param otherUrl life.ini ChatUrl is not the one asked last time
	 */
	static boolean due(long now, long checkedAt, boolean failed, boolean otherUrl)
	{
		return otherUrl || (checkedAt <= 0) || ((now - checkedAt) >= (failed ? RETRY_MS : REFRESH_MS));
	}

	/**
	 * Pure rule: the slots of one /props answer.
	 * @param body the body of the answer ({@code null} - none)
	 * @return {@code total_slots}, or 1 when the field is missing or not a positive number
	 */
	static int parse(String body)
	{
		if (body == null)
		{
			return 1;
		}
		final Matcher m = TOTAL_SLOTS.matcher(body);
		if (!m.find())
		{
			return 1;
		}
		try
		{
			return Math.max(1, Math.min(64, Integer.parseInt(m.group(1))));
		}
		catch (NumberFormatException e)
		{
			return 1;
		}
	}

	/**
	 * Pure rule (owner quiz 14.12 evening): do the jobs of ChatLaneJobs run in the second slot beside the chat?
	 * @param slots the slots of the chat server
	 * @param on life.ini ParallelJobs
	 */
	static boolean parallel(int slots, boolean on)
	{
		return on && (slots >= 2);
	}

	/**
	 * Pure rule: may a background job of life.ini ChatLaneJobs start on the chat server now? At most one such job at a time and at most
	 * ChatJobsPerMinute a minute - always. In the second slot ({@code parallel}) it starts at once: the chat may be busy and a player may
	 * have just spoken (the first slot stays the chat's). Without it (one slot or ParallelJobs false) - as since Core 28.11: only on an
	 * idle chat lane and after the quiet that follows a player's line.
	 * @param parallel {@link #parallel} of now
	 * @param chatUp the chat model answers (not marked down after an error)
	 * @param jobsOnChat background jobs of ChatLaneJobs waiting or running now
	 * @param laneBusy the chat lane runs or awaits something (a player's line, bot talk, a decision)
	 * @param quietLeftMs milliseconds left of the quiet after the last player's line
	 * @param startedLastMinute such jobs started within the last minute
	 * @param perMinute life.ini ChatJobsPerMinute
	 */
	static boolean jobMayStart(boolean parallel, boolean chatUp, int jobsOnChat, boolean laneBusy, long quietLeftMs, int startedLastMinute, int perMinute)
	{
		if (!chatUp || (jobsOnChat > 0) || (startedLastMinute >= perMinute))
		{
			return false;
		}
		return parallel || (!laneBusy && (quietLeftMs <= 0));
	}

	/**
	 * The slots of the chat server as known now (1 until the first answer); asks /props in the background when {@link #due}.
	 * @param chatUrl life.ini ChatUrl
	 */
	int slots(String chatUrl)
	{
		final long now = System.currentTimeMillis();
		if (due(now, _checkedAt, _failed, !chatUrl.equals(_url)) && _asking.compareAndSet(false, true))
		{
			ask(chatUrl);
		}
		return _slots;
	}

	/** Has /props been answered (or failed) at least once? */
	boolean known()
	{
		return _known;
	}

	/**
	 * A generation lost its connection to the chat server: the slots are asked again on the next use, and until the answer it counts as
	 * one slot (review 14.12: a server restarted with llm\slots_4b.txt = 1 must not get a background job beside a player's line).
	 */
	void recheck()
	{
		_slots = 1;
		_checkedAt = 0;
	}

	private void ask(String chatUrl)
	{
		final HttpRequest request;
		try
		{
			request = HttpRequest.newBuilder(URI.create(chatUrl + "/props")).timeout(Duration.ofSeconds(TIMEOUT_SECONDS)).GET().build();
		}
		catch (IllegalArgumentException e)
		{
			answered(chatUrl, 1, true, "bad address");
			return;
		}
		_http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).whenComplete((response, error) ->
		{
			if (error != null)
			{
				answered(chatUrl, 1, true, "no answer");
			}
			else if (response.statusCode() != 200)
			{
				answered(chatUrl, 1, true, "HTTP " + response.statusCode());
			}
			else
			{
				final int n = parse(response.body());
				answered(chatUrl, n, false, TOTAL_SLOTS.matcher(response.body()).find() ? "total_slots" : "no total_slots");
			}
		});
	}

	private void answered(String chatUrl, int slots, boolean failed, String how)
	{
		final boolean changed = !_known || (slots != _slots) || !chatUrl.equals(_url);
		_slots = slots;
		_failed = failed;
		_url = chatUrl;
		_checkedAt = System.currentTimeMillis();
		_known = true;
		_asking.set(false);
		if (changed)
		{
			final String text = "chat model " + chatUrl + ": " + slots + (slots == 1 ? " slot" : " slots") + " (/props: " + how + ") - " + (slots >= 2 ? "background jobs of ChatLaneJobs run in the second slot beside the chat while life.ini ParallelJobs is true" : "background jobs of ChatLaneJobs wait for a free chat model");
			LOGGER.info("AiLlm: " + text + ".");
			if (AiDebugLog.on("-"))
			{
				AiDebugLog.log("-", "LLM", text);
			}
		}
	}
}
