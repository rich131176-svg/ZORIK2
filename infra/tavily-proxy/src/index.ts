interface Env {
  TAVILY_API_KEY: string;
  ZHORIK_PROXY_TOKEN: string;
}

interface SearchRequest {
  query?: unknown;
}

const json = (value: unknown, status = 200): Response =>
  new Response(JSON.stringify(value), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
    },
  });

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    if (new URL(request.url).pathname !== "/search") {
      return json({ error: "not_found" }, 404);
    }
    if (request.method !== "POST") {
      return json({ error: "method_not_allowed" }, 405);
    }
    if (!env.TAVILY_API_KEY || !env.ZHORIK_PROXY_TOKEN) {
      return json({ error: "proxy_not_configured" }, 503);
    }

    const supplied = request.headers.get("authorization") ?? "";
    const expected = `Bearer ${env.ZHORIK_PROXY_TOKEN}`;
    if (supplied.length !== expected.length || supplied !== expected) {
      return json({ error: "unauthorized" }, 401);
    }

    let input: SearchRequest;
    try {
      input = await request.json() as SearchRequest;
    } catch {
      return json({ error: "invalid_json" }, 400);
    }
    const query = typeof input.query === "string" ? input.query.trim() : "";
    if (!query || query.length > 500) {
      return json({ error: "query_must_be_1_to_500_characters" }, 400);
    }

    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 20_000);
    try {
      const upstream = await fetch("https://api.tavily.com/search", {
        method: "POST",
        headers: {
          "authorization": `Bearer ${env.TAVILY_API_KEY}`,
          "content-type": "application/json",
          "accept": "application/json",
        },
        body: JSON.stringify({
          query,
          search_depth: "basic",
          max_results: 5,
          include_raw_content: "text",
          include_published_date: true,
        }),
        signal: controller.signal,
      });

      const raw = await upstream.text();
      if (!upstream.ok) {
        // Do not forward upstream HTML, request headers, or secrets to the client.
        return json({
          error: "tavily_upstream_error",
          upstream_status: upstream.status,
          detail: upstream.status === 403
            ? "Tavily rejected the proxy network request."
            : "Tavily search request failed.",
        }, upstream.status === 429 ? 429 : 502);
      }

      let payload: any;
      try {
        payload = JSON.parse(raw);
      } catch {
        return json({ error: "invalid_tavily_response" }, 502);
      }
      const results = Array.isArray(payload.results) ? payload.results : [];
      return json({
        results: results.slice(0, 5).map((item: any) => ({
          title: typeof item.title === "string" ? item.title : "",
          url: typeof item.url === "string" ? item.url : "",
          published_date: typeof item.published_date === "string" ? item.published_date : "",
          content: typeof item.raw_content === "string"
            ? item.raw_content.slice(0, 2500)
            : typeof item.content === "string" ? item.content.slice(0, 2500) : "",
        })).filter((item: any) => item.url.startsWith("https://") || item.url.startsWith("http://")),
      });
    } catch (error) {
      const timedOut = error instanceof Error && error.name === "AbortError";
      return json({ error: timedOut ? "upstream_timeout" : "upstream_unreachable" }, 502);
    } finally {
      clearTimeout(timeout);
    }
  },
};
