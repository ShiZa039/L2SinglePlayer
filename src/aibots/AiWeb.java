/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Agent settings (data/aibots/agent.ini) and the quiet web search of the LLM tools, with a local cache. No Mobius core API here.
 */
package org.l2jmobius.gameserver.aibots;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Web search for the "web" tool: when the knowledge base has no answer, the model may look it up like a player googles.
 * <ul>
 * <li>Providers: DuckDuckGo HTML page (no key, default) or the Brave Search API (free key, {@code BraveApiKey} in agent.ini).</li>
 * <li>Every query gets {@code WebQueryPrefix} ("Lineage 2 Interlude") so answers are about this chronicle, not High Five / Essence.</li>
 * <li>Answers are titles + snippets of the first results (no page download), at most {@value #MAX_ANSWER} characters.</li>
 * <li>Cache: {@code data/aibots/web_cache.txt} (query, time, answer per line). The same question is not searched twice in
 * {@value #CACHE_DAYS} days, and {@link AiKb#lookup} also searches the cache - what one bot found, all bots know.</li>
 * <li>At most one request per {@value #MIN_GAP_MS} ms, timeout {@value #TIMEOUT_S} s; failures return a short reason.</li>
 * </ul>
 */
final class AiWeb
{
	private static final Logger LOGGER = Logger.getLogger(AiWeb.class.getName());
	private static final Path CONFIG = Path.of("data", "aibots", "agent.ini");
	private static final Path CACHE = Path.of("data", "aibots", "web_cache.txt");
	private static final int MAX_ANSWER = 900;
	private static final int RESULTS = 4;
	private static final long MIN_GAP_MS = 5000;
	private static final int TIMEOUT_S = 8;
	private static final int CACHE_DAYS = 30;
	private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36";
	private static final String DEFAULT_CONFIG = String.join("\r\n", //
		"# AI bots: LLM agent settings (read on start and by //aibot reload)", //
		"# How many tool calls (kb = knowledge base, shop = shops nearby, status = own bag, web = internet) the model may make", //
		"# before answering. 0 = no tools. Each call costs one more model request (~2 s).", //
		"MaxLookups = 2", //
		"# Web search when the knowledge base has no answer: ddg (DuckDuckGo, no key), brave (Brave Search API, needs a key), off", //
		"WebSearch = ddg", //
		"# Free key from https://api.search.brave.com (only for WebSearch = brave). Stays on this PC.", //
		"BraveApiKey =", //
		"# Added to every web query so results are about this chronicle", //
		"WebQueryPrefix = Lineage 2 Interlude");
	private static final Pattern DDG_LINK = Pattern.compile("class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL);
	private static final Pattern DDG_SNIPPET = Pattern.compile("class=\"result__snippet\"[^>]*>(.*?)</a>", Pattern.DOTALL);

	/** One cached answer. */
	private record Cached(String query, long time, String answer, String norm)
	{
	}

	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(TIMEOUT_S)).followRedirects(HttpClient.Redirect.NORMAL).build();
	private static final List<Cached> CACHED = new ArrayList<>();
	private static volatile int _maxLookups = 2;
	private static volatile String _provider = "ddg";
	private static volatile String _braveKey = "";
	private static volatile String _prefix = "Lineage 2 Interlude";
	private static long _lastRequest;

	private AiWeb()
	{
	}

	// ---------------------------------------------------------------- settings

	/** Reads (or creates) agent.ini and the web cache. Called by AiBotManager.init and //aibot reload. */
	static synchronized void init()
	{
		try
		{
			if (!Files.exists(CONFIG))
			{
				Files.createDirectories(CONFIG.getParent());
				Files.writeString(CONFIG, DEFAULT_CONFIG, StandardCharsets.UTF_8);
			}
			for (String raw : Files.readAllLines(CONFIG, StandardCharsets.UTF_8))
			{
				final String line = raw.trim();
				final int eq = line.indexOf('=');
				if (line.isEmpty() || line.startsWith("#") || (eq <= 0))
				{
					continue;
				}
				final String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
				final String value = line.substring(eq + 1).trim();
				switch (key)
				{
					case "maxlookups" -> _maxLookups = Math.max(0, Math.min(4, parseInt(value, 2)));
					case "websearch" -> _provider = value.toLowerCase(Locale.ROOT);
					case "braveapikey" -> _braveKey = value;
					case "webqueryprefix" -> _prefix = value;
					default ->
					{
					}
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiWeb: cannot read " + CONFIG.toAbsolutePath() + ": " + e.getMessage());
		}
		loadCache();
		LOGGER.info("AiWeb: MaxLookups " + _maxLookups + ", web search " + _provider + (_provider.equals("brave") && _braveKey.isEmpty() ? " (NO KEY - off)" : "") + ", cache " + CACHED.size() + " answer(s).");
	}

	private static int parseInt(String value, int def)
	{
		try
		{
			return Integer.parseInt(value);
		}
		catch (NumberFormatException e)
		{
			return def;
		}
	}

	static int maxLookups()
	{
		return _maxLookups;
	}

	static boolean enabled()
	{
		return _provider.equals("ddg") || (_provider.equals("brave") && !_braveKey.isEmpty());
	}

	// ---------------------------------------------------------------- cache

	private static void loadCache()
	{
		synchronized (CACHED)
		{
			CACHED.clear();
			try
			{
				if (!Files.exists(CACHE))
				{
					return;
				}
				final long oldest = System.currentTimeMillis() - (CACHE_DAYS * 86_400_000L);
				for (String line : Files.readAllLines(CACHE, StandardCharsets.UTF_8))
				{
					final String[] parts = line.split("\t", 3);
					if (parts.length == 3)
					{
						final long time = parseLong(parts[1]);
						if (time >= oldest)
						{
							CACHED.add(new Cached(parts[0], time, parts[2], AiKb.norm(parts[0] + " " + parts[2])));
						}
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiWeb: cannot read " + CACHE.toAbsolutePath() + ": " + e.getMessage());
			}
		}
	}

	private static long parseLong(String value)
	{
		try
		{
			return Long.parseLong(value.trim());
		}
		catch (NumberFormatException e)
		{
			return 0;
		}
	}

	private static void remember(String query, String answer)
	{
		final long now = System.currentTimeMillis();
		synchronized (CACHED)
		{
			CACHED.add(new Cached(query, now, answer, AiKb.norm(query + " " + answer)));
			try
			{
				Files.createDirectories(CACHE.getParent());
				Files.writeString(CACHE, oneLine(query) + "\t" + now + "\t" + oneLine(answer) + "\r\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiWeb: cannot write " + CACHE.toAbsolutePath() + ": " + e.getMessage());
			}
		}
	}

	private static String oneLine(String text)
	{
		return text.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
	}

	/** Cached answers whose query/answer contain most of the words (for AiKb.lookup), newest first. */
	static List<String> searchCache(List<String> words, int limit)
	{
		final List<String> out = new ArrayList<>();
		if (words.isEmpty())
		{
			return out;
		}
		synchronized (CACHED)
		{
			for (int i = CACHED.size() - 1; (i >= 0) && (out.size() < limit); i--)
			{
				final Cached c = CACHED.get(i);
				int matched = 0;
				for (String w : words)
				{
					if ((" " + c.norm() + " ").contains(" " + w + " "))
					{
						matched++;
					}
				}
				if ((matched * 10) >= (words.size() * 7))
				{
					out.add("«" + c.query() + "»: " + (c.answer().length() > 400 ? c.answer().substring(0, 399) + "…" : c.answer()));
				}
			}
		}
		return out;
	}

	private static String cachedExact(String query)
	{
		final String q = AiKb.norm(query);
		synchronized (CACHED)
		{
			for (int i = CACHED.size() - 1; i >= 0; i--)
			{
				if (AiKb.norm(CACHED.get(i).query()).equals(q))
				{
					return CACHED.get(i).answer();
				}
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- search

	/**
	 * Searches the web (or the cache) for the model. Runs on the LLM worker thread (blocking, up to ~{@value #TIMEOUT_S} s).
	 * @param bot bot name for the debug log
	 * @param query the model's question
	 * @return answer text for the model (results or a short reason why there are none)
	 */
	static String search(String bot, String query)
	{
		if (!enabled())
		{
			return "поиск в интернете выключен (agent.ini WebSearch)";
		}
		final String cached = cachedExact(query);
		if (cached != null)
		{
			if (AiDebugLog.on(bot))
			{
				AiDebugLog.log(bot, "LLM", "web \"" + query + "\": from cache");
			}
			return cached;
		}
		synchronized (AiWeb.class)
		{
			final long wait = (_lastRequest + MIN_GAP_MS) - System.currentTimeMillis();
			if (wait > 0)
			{
				try
				{
					Thread.sleep(wait);
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
					return "поиск прерван";
				}
			}
			_lastRequest = System.currentTimeMillis();
		}
		final String full = (_prefix.isEmpty() ? "" : _prefix + " ") + query;
		final long started = System.currentTimeMillis();
		try
		{
			final List<String[]> results = _provider.equals("brave") ? brave(full) : duckDuckGo(bot, full);
			if (AiDebugLog.on(bot))
			{
				AiDebugLog.log(bot, "LLM", "web " + _provider + " \"" + full + "\": " + results.size() + " result(s) in " + (System.currentTimeMillis() - started) + " ms");
			}
			if (results.isEmpty())
			{
				return "в интернете ничего не нашлось";
			}
			final StringBuilder sb = new StringBuilder();
			for (String[] r : results)
			{
				final String line = "- " + r[0] + ": " + r[2] + " (" + host(r[1]) + ")\n";
				if ((sb.length() + line.length()) > MAX_ANSWER)
				{
					break;
				}
				sb.append(line);
			}
			final String answer = sb.toString().trim();
			remember(query, answer);
			return answer;
		}
		catch (Exception e)
		{
			if (AiDebugLog.on(bot))
			{
				AiDebugLog.log(bot, "LLM", "web " + _provider + " \"" + full + "\" FAILED after " + (System.currentTimeMillis() - started) + " ms: " + e);
			}
			return "интернет сейчас недоступен (" + e.getClass().getSimpleName() + ")";
		}
	}

	/** DuckDuckGo HTML results: [title, url, snippet]. */
	private static List<String[]> duckDuckGo(String bot, String query) throws Exception
	{
		final URI uri = URI.create("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8) + "&kl=wt-wt");
		final HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(TIMEOUT_S)).header("User-Agent", USER_AGENT).header("Accept", "text/html").header("Accept-Language", "ru,en;q=0.8").GET().build();
		final HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		final String html = response.body();
		final List<String[]> out = new ArrayList<>();
		final Matcher links = DDG_LINK.matcher(html);
		final Matcher snippets = DDG_SNIPPET.matcher(html);
		while (links.find() && (out.size() < RESULTS))
		{
			String url = links.group(1).replace("&amp;", "&");
			final int uddg = url.indexOf("uddg=");
			if (uddg >= 0)
			{
				final int end = url.indexOf('&', uddg);
				url = URLDecoder.decode(url.substring(uddg + 5, end < 0 ? url.length() : end), StandardCharsets.UTF_8);
			}
			final String snippet = snippets.find() ? text(snippets.group(1)) : "";
			if (url.contains("duckduckgo.com/y.js"))
			{
				continue; // Advertisement.
			}
			out.add(new String[]
			{
				text(links.group(2)),
				url,
				snippet
			});
		}
		if (out.isEmpty() && AiDebugLog.on(bot))
		{
			AiDebugLog.log(bot, "LLM", "web ddg: HTTP " + response.statusCode() + ", " + html.length() + " chars, no results parsed" + (html.contains("anomaly") ? " (DuckDuckGo asks for a captcha - try WebSearch = brave)" : "") + ", start: " + oneLine(html.substring(0, Math.min(300, html.length()))));
		}
		return out;
	}

	/** Brave Search API results: [title, url, snippet]. */
	private static List<String[]> brave(String query) throws Exception
	{
		final URI uri = URI.create("https://api.search.brave.com/res/v1/web/search?count=" + RESULTS + "&q=" + URLEncoder.encode(query, StandardCharsets.UTF_8));
		final HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(TIMEOUT_S)).header("Accept", "application/json").header("X-Subscription-Token", _braveKey).GET().build();
		final HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() != 200)
		{
			throw new IllegalStateException("HTTP " + response.statusCode());
		}
		final List<String[]> out = new ArrayList<>();
		for (Object r : AiData.getList(AiData.get(AiData.parseJson(response.body()), "web"), "results"))
		{
			if (out.size() < RESULTS)
			{
				out.add(new String[]
				{
					text(AiData.getString(r, "title", "")),
					AiData.getString(r, "url", ""),
					text(AiData.getString(r, "description", ""))
				});
			}
		}
		return out;
	}

	/** HTML fragment -> plain text. */
	private static String text(String html)
	{
		return html.replaceAll("(?s)<[^>]+>", "").replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replaceAll("\\s+", " ").trim();
	}

	private static String host(String url)
	{
		try
		{
			final String h = URI.create(url).getHost();
			return h == null ? url : h.replaceFirst("^www\\.", "");
		}
		catch (Exception e)
		{
			return url;
		}
	}
}
