function coordinate(value, limit) {
    if (value === null || !/^-?\d+(?:\.\d+)?$/.test(value)) return null;
    const number = Number(value);
    return Math.abs(number) <= limit ? number.toFixed(2) : null;
}

function upstreamFailure(stage, details = {}) {
    console.warn("WeatherAPI upstream failure", { stage, ...details });
    return Response.json({ error: "Weather data temporarily unavailable" }, { status: 502 });
}

export default {
    async fetch(request, env, context) {
        const url = new URL(request.url);
        if (url.pathname !== "/weather") return new Response(null, { status: 404 });
        if (request.method !== "GET") {
            return new Response(null, { status: 405, headers: { Allow: "GET" } });
        }
        const lat = coordinate(url.searchParams.get("lat"), 90);
        const lon = coordinate(url.searchParams.get("lon"), 180);
        if (lat === null || lon === null) {
            return Response.json({ error: "Invalid coordinates" }, { status: 400 });
        }
        const apiKey = env.WEATHER_API_KEY?.trim();
        if (!apiKey) {
            return Response.json({ error: "Weather service is unconfigured" }, { status: 503 });
        }

        url.search = new URLSearchParams({ lat, lon }).toString();
        const cacheKey = new Request(url);
        const cache = caches.default;
        const cached = await cache.match(cacheKey);
        if (cached) return cached;

        const upstream = new URL("https://api.weatherapi.com/v1/current.json");
        upstream.search = new URLSearchParams({ key: apiKey, q: `${lat},${lon}` }).toString();
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 8000);
        let stage = "fetch";
        let response, body;
        try {
            response = await fetch(upstream.toString(), { signal: controller.signal, redirect: "manual" });
            if (response.status >= 300 && response.status < 400) {
                return upstreamFailure("redirect", { status: response.status });
            }
            stage = "read_response";
            body = await response.text();
        } catch (error) {
            const errorType = error instanceof TypeError ? "TypeError" : "Error";
            return upstreamFailure(controller.signal.aborted ? "timeout" : stage, { errorType });
        } finally {
            clearTimeout(timer);
        }
        let data;
        try {
            data = JSON.parse(body);
        } catch {
            return upstreamFailure("invalid_json", { status: response.status });
        }
        if (!response.ok) {
            const code = data?.error?.code;
            return upstreamFailure("http", {
                status: response.status,
                ...(Number.isInteger(code) ? { code } : {}),
            });
        }
        const current = data?.current;
        if (!Number.isFinite(current?.temp_c) || !Number.isInteger(current?.condition?.code)) {
            return upstreamFailure("invalid_response", { status: response.status });
        }
        const result = Response.json({
            tempC: current.temp_c,
            conditionCode: current.condition.code,
            fetchedAt: Math.floor(Date.now() / 1000),
        }, { headers: { "Cache-Control": "public, max-age=900" } });
        context.waitUntil(cache.put(cacheKey, result.clone()));
        return result;
    },
};
