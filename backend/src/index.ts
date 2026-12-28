import { cacheKey, decodeGeohash, importPrivateKey, isGeohash5, slim, type SlimForecast, weatherKitJwt, weatherKitUrl } from "./lib.ts";
import { airHistoryUrls, dailyAirMeans, mergeHours, isWaterKind, lakeTemp, nearestSst, sstUrl, type Sst, type WaterAnswer, type WaterKind } from "./water.ts";
import {
  datumsUrl,
  harconUrl,
  hasDatums,
  nearestStations,
  parseStationList,
  stationListUrl,
  toTideStation,
  type StationRef,
  type TideStationJSON,
} from "./tide.ts";
import { digest, isAngler, MAX_BODY, parseTrip, totals } from "./trip.ts";
import { dailyBudget, mapShare, secondsToReset, spend } from "./budget.ts";

interface KV {
  get(key: string): Promise<string | null>;
  put(key: string, value: string, opts?: { expirationTtl?: number }): Promise<void>;
}

export interface Env {
  WX_CACHE: KV;
  WEATHERKIT_TEAM_ID: string;
  WEATHERKIT_SERVICE_ID: string;
  WEATHERKIT_KEY_ID: string;
  /** PKCS#8 PEM (.p8) — set with `wrangler secret put WEATHERKIT_PRIVATE_KEY`. */
  WEATHERKIT_PRIVATE_KEY: string;
  /** Workers Rate Limiting binding (`[[ratelimits]]` in wrangler.toml). */
  UPSTREAM_LIMITER?: RateLimit;
  /** Opt-in shared trips (D1, see schema.sql). */
  TRIPS?: D1;
  TRIP_LIMITER?: RateLimit;
  /** WeatherKit calls allowed per UTC day across all app clients (budget.ts). Default 5000. */
  DAILY_WEATHERKIT_BUDGET?: string;
}

/**
 * Who is asking. The apps: misses limited per IP, the app budget, saved copies only on request
 * (`x-accept-stale`), and every answer kept (hourly key plus the saved copy).
 *
 * The forecast web pages (web.ts, reachable only through a service binding): no per-IP limit
 * and no spend here, because the web worker keeps its own daily budget and reserves before it
 * asks (web/src/budget.ts); never a saved copy (a page keeps its own last result). Only the
 * 24-hour water answer is written for them, which saves three calls on the next refresh; the
 * hourly forecast keys would never be read again, so they are not written (KV writes are the
 * scarce resource on the free plan).
 */
export interface Policy {
  allow(): Promise<boolean>;
  spend(cost: number, now: Date): Promise<boolean>;
  acceptStale: boolean;
  /** Write the hourly forecast key and the saved copies (`wxlast:`, `waterlast:`). */
  keepCopies: boolean;
  /**
   * The colours of the water map (`for=map`, app 1.6.0): a new area costs up to twelve
   * forecasts, so they stop at a share of the day's budget and the rest is left for saved spots
   * and tapped waters. A forecast up to three hours old is good enough, and at sea only the
   * satellite counts, never the air model.
   */
  isMap?: boolean;
}

export const appPolicy = (req: Request, env: Env): Policy => {
  const isMap = new URL(req.url).searchParams.get("for") === "map";
  const budget = dailyBudget(env.DAILY_WEATHERKIT_BUDGET);
  return {
    allow: () => allowUpstream(req, env),
    spend: (cost, now) => spend(env.WX_CACHE, isMap ? mapShare(budget) : budget, cost, now),
    acceptStale: acceptsStale(req),
    keepCopies: true,
    isMap,
  };
};

export const webPolicy: Policy = {
  allow: async () => true,
  spend: async () => true,
  acceptStale: false,
  keepCopies: false,
};

interface D1 {
  prepare(sql: string): { bind(...values: unknown[]): { run(): Promise<unknown> } };
}

interface RateLimit {
  limit(opts: { key: string }): Promise<{ success: boolean }>;
}

/**
 * Cache hits are cheap; cache misses cost a WeatherKit call or NOAA requests
 * plus a KV write. Misses are limited per client IP so a script walking the
 * geohash grid cannot drain the WeatherKit quota from one address.
 */
async function allowUpstream(req: Request, env: Env): Promise<boolean> {
  if (!env.UPSTREAM_LIMITER) return true;
  const ip = req.headers.get("cf-connecting-ip") ?? "unknown";
  return (await env.UPSTREAM_LIMITER.limit({ key: ip })).success;
}

const tooMany = () => json({ error: "rate limited" }, 429, { "retry-after": "60" });

const DAY = 86_400;

/** How old a forecast may be to colour the map. */
const MAP_REUSE_MS = 3 * 3600 * 1000;

/** The apps give up after 10 seconds: a slow upstream must fail in time to answer them. */
const UPSTREAM_MS = 4500;
const upstreamFetch = (url: string, headers: Record<string, string>) =>
  fetch(url, { headers, signal: AbortSignal.timeout(UPSTREAM_MS) });

/**
 * A cache write must never cost the answer it saves: KV refuses writes past the plan's daily
 * number, and more than about one a second to the same key.
 */
async function keep(env: Env, key: string, value: string, expirationTtl: number): Promise<void> {
  try {
    await env.WX_CACHE.put(key, value, { expirationTtl });
  } catch (e) {
    console.warn("cache write refused", key.split(":")[0], String(e));
  }
}

/** The last good answer under `key`, for clients that accept one; null when there is none. */
async function savedCopy(env: Env, key: string, policy: Policy): Promise<string | null> {
  return policy.acceptStale ? await env.WX_CACHE.get(key) : null;
}
const staleAnswer = (body: string) => json(body, 200, { "x-cache": "stale", "cache-control": "no-store" });

/** Today's WeatherKit budget is spent and nothing is saved for this cell. Never cached. */
const budgetSpent = (now: Date) => {
  const retry = secondsToReset(now);
  return json({ error: "budget", retryAfter: retry }, 503, { "retry-after": String(retry), "cache-control": "no-store" });
};

/**
 * Saved answers are served only to clients that ask for them with `x-accept-stale: 1`: app
 * 1.2.0 cannot tell a saved answer from a fresh one, so it gets the 503 and uses its own copy.
 */
const acceptsStale = (req: Request) => req.headers.get("x-accept-stale") === "1";

/** Last good answers, kept past their hourly/daily keys to stand in while the budget is spent or the upstream is down. */
const lastWxKey = (gh: string) => `wxlast:${gh}`;
const lastWaterKey = (kind: WaterKind, gh: string) => `waterlast:${kind}:${gh}`;

/** JSON API only: nothing may be rendered, framed or sniffed as another type. */
const SECURITY_HEADERS = {
  "strict-transport-security": "max-age=31536000; includeSubDomains",
  "x-content-type-options": "nosniff",
  "content-security-policy": "default-src 'none'; frame-ancestors 'none'",
  "referrer-policy": "no-referrer",
};

const json = (body: unknown, status = 200, extra: Record<string, string> = {}) =>
  new Response(typeof body === "string" ? body : JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", ...SECURITY_HEADERS, ...extra },
  });

export async function weather(gh: string, env: Env, policy: Policy): Promise<Response> {
  const now = new Date();
  const key = cacheKey(gh, now);
  const cached = await env.WX_CACHE.get(key);
  if (cached) return json(cached, 200, { "x-cache": "hit", "cache-control": "public, max-age=900" });
  if (policy.isMap) {
    const last = await env.WX_CACHE.get(lastWxKey(gh));
    if (last && now.getTime() - Date.parse((JSON.parse(last) as SlimForecast).fetchedAt) < MAP_REUSE_MS) {
      return json(last, 200, { "x-cache": "hit", "cache-control": "public, max-age=900" });
    }
  }
  if (!(await policy.allow())) return tooMany();
  if (!(await policy.spend(1, now))) {
    // The saved copy carries its own `fetchedAt`, so the app can say how old it is.
    const stale = await savedCopy(env, lastWxKey(gh), policy);
    return stale ? staleAnswer(stale) : budgetSpent(now);
  }

  const slimmed = await freshWeather(gh, env, now);
  if ("status" in slimmed) {
    const stale = await savedCopy(env, lastWxKey(gh), policy);
    return stale ? staleAnswer(stale) : json({ error: "upstream", status: slimmed.status }, 502);
  }
  const body = JSON.stringify(slimmed);
  if (policy.keepCopies) {
    // Entry is keyed by hour; keep it a little past the hour for slow clocks.
    await Promise.all([keep(env, key, body, 3900), keep(env, lastWxKey(gh), body, 3 * DAY)]);
  }
  return json(body, 200, { "x-cache": "miss", "cache-control": "public, max-age=900" });
}

/** The forecast from WeatherKit, or why there is none (HTTP status, "empty", "unreachable"). */
async function freshWeather(gh: string, env: Env, now: Date): Promise<SlimForecast | { status: number | string }> {
  try {
    const token = await weatherKitToken(env, now);
    const upstream = await upstreamFetch(weatherKitUrl(gh, now), { authorization: `Bearer ${token}` });
    if (!upstream.ok) return { status: upstream.status };
    const slimmed = slim(gh, await upstream.json(), now);
    // An empty forecast is unusable to the app; do not pin it in the cache for an hour.
    return slimmed.hours.length === 0 ? { status: "empty" } : slimmed;
  } catch {
    return { status: "unreachable" };
  }
}

// NOAA answers 403 to a request with no User-Agent, and Workers send none by default.
const NOAA_HEADERS = { "user-agent": "BiteCurve/1.0 (+https://apps.dautov.dev/bitecurve/)" };

async function stations(env: Env): Promise<StationRef[] | null> {
  const cached = await env.WX_CACHE.get("tide:stations");
  if (cached) return JSON.parse(cached);
  const res = await upstreamFetch(stationListUrl(), NOAA_HEADERS);
  if (!res.ok) return null;
  const list = parseStationList(await res.json());
  // An empty list is a broken response, not "no stations anywhere": caching
  // its consequence would mark every cell as station-less for 30 days.
  if (list.length === 0) return null;
  await keep(env, "tide:stations", JSON.stringify(list), 7 * DAY);
  return list;
}

/** Stations tried for one cell: each costs two NOAA requests. */
const MAX_STATIONS_ASKED = 3;
/** How much farther than the nearest station a more complete one may stand. */
const NEIGHBOUR_KM = 5;

/** Why `/tide` answered the way it did. Added after app 1.2.0, which reads `station` only. */
export type TideStatus = "ok" | "none_in_range" | "no_constituents";

/**
 * Harmonic constants for the nearest NOAA station to a geohash-5 cell.
 * `{ station: null }` is not an error, so the app can stop asking; `status` says why:
 * `none_in_range` (no harmonic station within 40 km) or `no_constituents` (the nearest
 * station has none of the constituents the engine evaluates; `nearest` names it).
 * Constants change rarely: cached 30 days per cell, one day for `no_constituents`, which
 * may be a gap in NOAA's data that gets filled.
 */
export async function tide(gh: string, env: Env, policy: Policy): Promise<Response> {
  const key = `tide:${gh}`;
  const headers = { "cache-control": "public, max-age=86400" };
  const cached = await env.WX_CACHE.get(key);
  if (cached) return json(cached, 200, { ...headers, "x-cache": "hit" });
  if (!(await policy.allow())) return tooMany();

  const list = await stations(env);
  if (!list) return json({ error: "upstream" }, 502);
  const { lat, lon } = decodeGeohash(gh);
  const inReach = nearestStations(list, lat, lon);

  // The nearest station with usable constants. A few stations have constituents but no datums:
  // their heights sit on a mean level of 0. A complete neighbour is better only when it stands
  // practically beside it: the times, which the score uses, come from the right bay first.
  let near = inReach[0] ?? null;
  let station: TideStationJSON | null = null;
  let settled = true;
  const started = Date.now();
  for (const candidate of inReach.slice(0, MAX_STATIONS_ASKED)) {
    if (station && near && candidate.km - near.km > NEIGHBOUR_KM) break;
    // One round may take the whole upstream timeout, and the apps wait 10 s in all.
    if (Date.now() - started > 4000) {
      settled = false;
      break;
    }
    const id = candidate.station.id;
    let h: Response, d: Response, constants: unknown, datums: unknown;
    try {
      [h, d] = await Promise.all([upstreamFetch(harconUrl(id), NOAA_HEADERS), upstreamFetch(datumsUrl(id), NOAA_HEADERS)]);
      if (h.ok && d.ok) [constants, datums] = await Promise.all([h.json(), d.json()]);
    } catch (e) {
      // Timed out or unreadable.
      if (!station) throw e;
      settled = false;
      break;
    }
    // The station found already is a good answer; its neighbour is asked again tomorrow.
    if (station && !(h.ok && d.ok)) {
      settled = false;
      break;
    }
    // Fail now rather than cache a wrong station for 30 days.
    if (!h.ok) return json({ error: "upstream", status: h.status }, 502);
    if (!d.ok) return json({ error: "upstream", status: d.status }, 502);
    const usable = toTideStation(candidate.station, constants, datums);
    const complete = usable !== null && hasDatums(datums);
    if (usable && (complete || !station)) {
      station = usable;
      near = candidate;
    }
    if (complete) break;
  }
  if (!station && !settled) return json({ error: "upstream" }, 502);
  const status: TideStatus = station ? "ok" : near ? "no_constituents" : "none_in_range";
  const km = near ? Math.round(near.km * 10) / 10 : null;
  const body = JSON.stringify({
    gh,
    station,
    // Kept as before (null without a usable station) for app 1.2.0.
    km: station ? km : null,
    status,
    ...(status === "no_constituents" && near ? { nearest: { id: near.station.id, name: near.station.name, km } } : {}),
  });
  await keep(env, key, body, status === "no_constituents" || !settled ? DAY : 30 * DAY);
  return json(body, 200, { ...headers, "x-cache": "miss" });
}

async function weatherKitToken(env: Env, now: Date): Promise<string> {
  const privateKey = await importPrivateKey(env.WEATHERKIT_PRIVATE_KEY);
  return weatherKitJwt(
    { teamId: env.WEATHERKIT_TEAM_ID, serviceId: env.WEATHERKIT_SERVICE_ID, keyId: env.WEATHERKIT_KEY_ID, privateKey },
    now,
  );
}

/**
 * Lake model: 30 days of air temperature from WeatherKit. Null when there is too little
 * history; "failed" when WeatherKit did not answer, which says nothing about the water.
 */
async function modelledFromAir(gh: string, env: Env, now: Date): Promise<number | null | "failed"> {
  try {
    const headers = { authorization: `Bearer ${await weatherKitToken(env, now)}` };
    const answers = await Promise.all(airHistoryUrls(gh, now).map((u) => upstreamFetch(u, headers)));
    // A missing stretch would bias the model towards the days that did arrive.
    if (answers.some((r) => !r.ok)) return "failed";
    return lakeTemp(dailyAirMeans(mergeHours(await Promise.all(answers.map((r) => r.json())))));
  } catch {
    return "failed";
  }
}

/** The satellite value near a cell; null when no sea cell is in reach, "failed" when NOAA did not answer. */
async function satellite(gh: string): Promise<Sst | null | "failed"> {
  try {
    const res = await upstreamFetch(sstUrl(gh), NOAA_HEADERS);
    if (!res.ok) return "failed";
    const { lat, lon } = decodeGeohash(gh);
    return nearestSst(await res.json(), lat, lon);
  } catch {
    return "failed";
  }
}

/**
 * Estimated water temperature for a cell (see water.ts). Sea cells use the satellite
 * analysis; when NOAA does not answer, its last value for the cell (a few days old, still
 * closer than the air), and only then the air model, so one free upstream is never the only
 * source. Changes by tenths of a degree a day: cached 24 hours, 2 hours when there is no
 * estimate or the air model only stands in for the satellite. A failed lookup is not cached.
 */
export async function water(gh: string, kind: WaterKind, env: Env, policy: Policy): Promise<Response> {
  const key = `water:${kind}:${gh}`;
  const headers = { "cache-control": "public, max-age=3600" };
  // "The satellite sees nothing here" is known to the map only: a spot still gets the air model.
  const noSatelliteKey = `waternosst:${gh}`;
  const seaMap = policy.isMap === true && kind === "salt";
  const cached = (await env.WX_CACHE.get(key)) ?? (seaMap ? await env.WX_CACHE.get(noSatelliteKey) : null);
  if (cached) return json(cached, 200, { ...headers, "x-cache": "hit" });
  if (!(await policy.allow())) return tooMany();

  const now = new Date();
  const answer: WaterAnswer = { gh, kind, tempC: null, source: null, asOf: now.toISOString() };
  const lastKey = lastWaterKey(kind, gh);
  const standInKey = `waterair:${gh}`;
  let standIn = false;
  if (kind === "salt") {
    const sst = await satellite(gh);
    if (sst === "failed") {
      const last = await savedCopy(env, lastKey, policy);
      if (last && (JSON.parse(last) as WaterAnswer).source === "sst") return staleAnswer(last);
      if (seaMap) return json({ error: "upstream" }, 502);
      // Kept apart from the real answers, so it never hides a saved satellite reading.
      const kept = await env.WX_CACHE.get(standInKey);
      if (kept) return json(kept, 200, { ...headers, "x-cache": "hit" });
      standIn = true;
    } else if (sst) {
      Object.assign(answer, { tempC: sst.tempC, source: "sst", asOf: sst.asOf });
    }
  }
  if (answer.tempC === null && seaMap) {
    const body = JSON.stringify(answer);
    await keep(env, noSatelliteKey, body, DAY);
    return json(body, 200, { ...headers, "x-cache": "miss" });
  }
  if (answer.tempC === null) {
    // The air model costs three WeatherKit calls.
    const affordable = await policy.spend(3, now);
    const modelled = affordable ? await modelledFromAir(gh, env, now) : "failed";
    if (modelled === "failed") {
      const stale = await savedCopy(env, lastKey, policy);
      if (stale) return staleAnswer(stale);
      return affordable ? json({ error: "upstream" }, 502) : budgetSpent(now);
    }
    if (modelled !== null) Object.assign(answer, { tempC: modelled, source: "air" });
  }
  const body = JSON.stringify(answer);
  await keep(env, standIn ? standInKey : key, body, answer.tempC === null || standIn ? 2 * 3600 : 24 * 3600);
  if (answer.tempC !== null && !standIn && policy.keepCopies) await keep(env, lastKey, body, 10 * DAY);
  return json(body, 200, { ...headers, "x-cache": "miss" });
}

/** The request body as JSON, or null when it is too large or not JSON. */
async function smallJson(req: Request): Promise<unknown> {
  // A declared length is required: a chunked body could otherwise be buffered whole before
  // its size is known.
  const declared = Number(req.headers.get("content-length") ?? Number.NaN);
  if (!Number.isInteger(declared) || declared < 2 || declared > MAX_BODY) return null;
  const text = await req.text();
  if (text.length > MAX_BODY) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

/**
 * `POST /trip` stores one shared trip; `POST /trip/delete` removes everything sent under an
 * angler id. Neither touches WeatherKit or NOAA, and the caller's address is used for the
 * rate limit only, never stored.
 */
async function trips(path: string, req: Request, env: Env): Promise<Response> {
  if (!env.TRIPS) return json({ error: "sharing is not set up" }, 503);
  if (env.TRIP_LIMITER) {
    const ip = req.headers.get("cf-connecting-ip") ?? "unknown";
    if (!(await env.TRIP_LIMITER.limit({ key: ip })).success) return tooMany();
  }
  const body = await smallJson(req);
  if (path === "/trip/delete") {
    const angler = (body as { angler?: unknown } | null)?.angler;
    if (!isAngler(angler)) return json({ error: "bad request" }, 400);
    await env.TRIPS.prepare("DELETE FROM trips WHERE angler = ?").bind(angler).run();
    return new Response(null, { status: 204, headers: SECURITY_HEADERS });
  }
  const trip = parseTrip(body);
  if (!trip) return json({ error: "bad request" }, 400);
  const payload = JSON.stringify(trip);
  const { hours, catches } = totals(trip);
  await env.TRIPS.prepare(
    "INSERT OR IGNORE INTO trips (received, angler, digest, gh, month, water, species, hours, catches, payload) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
  )
    .bind(new Date().toISOString().slice(0, 7), trip.angler, await digest(payload), trip.gh, trip.month, trip.water,
      trip.species, hours, catches, payload)
    .run();
  return new Response(null, { status: 204, headers: SECURITY_HEADERS });
}

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url);
    if (url.pathname === "/health") return json({ ok: true });
    if (req.method === "POST" && (url.pathname === "/trip" || url.pathname === "/trip/delete")) {
      try {
        return await trips(url.pathname, req, env);
      } catch {
        return json({ error: "storage" }, 502);
      }
    }
    if (req.method !== "GET" || !["/wx", "/tide", "/water"].includes(url.pathname)) {
      return json({ error: "not found" }, 404);
    }
    const gh = url.searchParams.get("gh");
    if (!isGeohash5(gh)) return json({ error: "gh must be a 5-character geohash" }, 400);
    const kind = url.searchParams.get("kind");
    if (url.pathname === "/water" && !isWaterKind(kind)) return json({ error: "kind must be salt or fresh" }, 400);
    try {
      const policy = appPolicy(req, env);
      if (url.pathname === "/water") return await water(gh, kind as WaterKind, env, policy);
      return await (url.pathname === "/wx" ? weather(gh, env, policy) : tide(gh, env, policy));
    } catch {
      // Upstream reset, timed out or sent something that is not JSON.
      return json({ error: "upstream" }, 502);
    }
  },
};
