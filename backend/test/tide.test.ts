import assert from "node:assert/strict";
import { test } from "node:test";
import { haversineKm, nearestStations, parseStationList, toTideStation } from "../src/tide.ts";
import worker from "../src/index.ts";

// Shapes per CO-OPS mdapi docs; values are illustrative, not real station data.
const stationList = {
  stations: [
    { id: "9414290", name: "San Francisco", lat: 37.8063, lng: -122.4659 },
    { id: "9414750", name: "Alameda", lat: 37.772, lng: -122.3 },
    { id: "bad", name: "No coords" },
  ],
};
const harcon = {
  HarmonicConstituents: [
    { number: 1, name: "M2", amplitude: 0.58, phase_GMT: 330.1, phase_local: 0, speed: 28.984104 },
    { number: 2, name: "S2", amplitude: 0.13, phase_GMT: 333.2, phase_local: 0, speed: 30 },
    { number: 4, name: "K1", amplitude: 0.37, phase_GMT: 105.9, phase_local: 0, speed: 15.041069 },
    { number: 7, name: "M4", amplitude: 0.01, phase_GMT: 10, phase_local: 0, speed: 57.96 },
    { number: 9, name: "O1", amplitude: null, phase_GMT: 90 },
  ],
};
const datums = { datums: [{ name: "MLLW", value: 1.2 }, { name: "MSL", value: 2.15 }] };

test("station list parsing drops entries without coordinates", () => {
  const list = parseStationList(stationList);
  assert.equal(list.length, 2);
  assert.deepEqual(list[0], { id: "9414290", name: "San Francisco", lat: 37.8063, lon: -122.4659 });
  assert.deepEqual(parseStationList({}), []);
});

test("haversine and nearest station within range", () => {
  assert.ok(Math.abs(haversineKm(0, 0, 0, 1) - 111.19) < 0.1);
  const list = parseStationList(stationList);
  assert.equal(nearestStations(list, 37.78, -122.31)[0]?.station.id, "9414750");
  assert.equal(nearestStations(list, 37.8, -122.47)[0]?.station.id, "9414290");
  assert.equal(nearestStations(list, 39.5, -122.4)[0], undefined); // ~190 km inland
  assert.equal(nearestStations([], 0, 0)[0], undefined);
});

test("harcon converts to engine TideStation", () => {
  const ref = { id: "9414290", name: "San Francisco", lat: 0, lon: 0 };
  const st = toTideStation(ref, harcon, datums)!;
  assert.equal(st.meanLevel.toFixed(2), "0.95");
  assert.deepEqual(
    st.constituents.map((c) => c.name),
    ["M2", "S2", "K1"],
  );
  assert.deepEqual(st.constituents[0], { name: "M2", amplitude: 0.58, phase: 330.1 });
  assert.equal(toTideStation(ref, harcon, null)!.meanLevel, 0);
  assert.equal(toTideStation(ref, { HarmonicConstituents: [] }, datums), null);
});

test("worker /tide: nearest station, no-station result, caching", async () => {
  const store = new Map<string, string>();
  const env = {
    WX_CACHE: { get: async (k: string) => store.get(k) ?? null, put: async (k: string, v: string) => void store.set(k, v) },
    WEATHERKIT_TEAM_ID: "T",
    WEATHERKIT_SERVICE_ID: "S",
    WEATHERKIT_KEY_ID: "K",
    WEATHERKIT_PRIVATE_KEY: "",
  };
  const calls: string[] = [];
  const realFetch = globalThis.fetch;
  globalThis.fetch = (async (input: any) => {
    const u = String(input);
    calls.push(u);
    if (u.includes("stations.json")) return new Response(JSON.stringify(stationList));
    if (u.includes("/harcon.json")) return new Response(JSON.stringify(harcon));
    if (u.includes("/datums.json")) return new Response(JSON.stringify(datums));
    return new Response("", { status: 404 });
  }) as typeof fetch;
  try {
    assert.equal((await worker.fetch(new Request("https://x/tide?gh=zz"), env)).status, 400);

    // 9q8zh: cell centre near the Golden Gate.
    const miss = await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env);
    assert.equal(miss.status, 200);
    assert.equal(miss.headers.get("x-cache"), "miss");
    const body = await miss.json();
    assert.equal(body.station.id, "9414290");
    assert.ok(body.km < 40);
    assert.equal(calls.length, 3);

    const hit = await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env);
    assert.equal(hit.headers.get("x-cache"), "hit");
    assert.equal(calls.length, 3);

    // 9qdc4: Fresno, no station in range; station list comes from cache.
    const inland = await (await worker.fetch(new Request("https://x/tide?gh=9qdc4"), env)).json();
    assert.equal(inland.station, null);
    assert.equal(calls.length, 3);
  } finally {
    globalThis.fetch = realFetch;
  }
});

test("worker /tide: NOAA failures are not cached", async () => {
  const store = new Map<string, string>();
  const env = {
    WX_CACHE: { get: async (k: string) => store.get(k) ?? null, put: async (k: string, v: string) => void store.set(k, v) },
    WEATHERKIT_TEAM_ID: "T",
    WEATHERKIT_SERVICE_ID: "S",
    WEATHERKIT_KEY_ID: "K",
    WEATHERKIT_PRIVATE_KEY: "",
  };
  const realFetch = globalThis.fetch;
  let datumsStatus = 503;
  let listBody: unknown = { stations: [] };
  globalThis.fetch = (async (input: any) => {
    const u = String(input);
    if (u.includes("stations.json")) return new Response(JSON.stringify(listBody));
    if (u.includes("/harcon.json")) return new Response(JSON.stringify(harcon));
    if (u.includes("/datums.json")) return new Response(JSON.stringify(datums), { status: datumsStatus });
    return new Response("", { status: 404 });
  }) as typeof fetch;
  try {
    // Empty station list: upstream error, nothing cached.
    assert.equal((await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env)).status, 502);
    assert.equal(store.size, 0);

    // Datums down: no station with a wrong mean level gets cached.
    listBody = stationList;
    assert.equal((await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env)).status, 502);
    assert.ok(!store.has("tide:9q8zh"));

    datumsStatus = 200;
    const ok = await (await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env)).json();
    assert.ok(ok.station.meanLevel > 0);
  } finally {
    globalThis.fetch = realFetch;
  }
});

test("worker: cache misses are rate limited per IP, hits are not", async () => {
  const store = new Map<string, string>([["tide:9q8zh", JSON.stringify({ gh: "9q8zh", station: null, km: null })]]);
  const keys: string[] = [];
  const env = {
    WX_CACHE: { get: async (k: string) => store.get(k) ?? null, put: async (k: string, v: string) => void store.set(k, v) },
    WEATHERKIT_TEAM_ID: "T",
    WEATHERKIT_SERVICE_ID: "S",
    WEATHERKIT_KEY_ID: "K",
    WEATHERKIT_PRIVATE_KEY: "",
    UPSTREAM_LIMITER: { limit: async ({ key }: { key: string }) => (keys.push(key), { success: false }) },
  };
  const headers = { "cf-connecting-ip": "203.0.113.7" };
  const hit = await worker.fetch(new Request("https://x/tide?gh=9q8zh", { headers }), env);
  assert.equal(hit.status, 200);
  assert.equal(keys.length, 0);

  const miss = await worker.fetch(new Request("https://x/tide?gh=9qdc4", { headers }), env);
  assert.equal(miss.status, 429);
  assert.deepEqual(keys, ["203.0.113.7"]);
  const wx = await worker.fetch(new Request("https://x/wx?gh=u33dc", { headers }), env);
  assert.equal(wx.status, 429);
});

test("worker /tide: says why there is no station, and keeps a constants gap for one day only", async () => {
  const store = new Map<string, string>();
  const ttls = new Map<string, number | undefined>();
  const env = {
    WX_CACHE: {
      get: async (k: string) => store.get(k) ?? null,
      put: async (k: string, v: string, o?: { expirationTtl?: number }) => void (store.set(k, v), ttls.set(k, o?.expirationTtl)),
    },
    WEATHERKIT_TEAM_ID: "T",
    WEATHERKIT_SERVICE_ID: "S",
    WEATHERKIT_KEY_ID: "K",
    WEATHERKIT_PRIVATE_KEY: "",
  };
  let harconBody: unknown = { HarmonicConstituents: [{ name: "M4", amplitude: 0.01, phase_GMT: 10 }] };
  const realFetch = globalThis.fetch;
  globalThis.fetch = (async (input: any) => {
    const u = String(input);
    if (u.includes("stations.json")) return new Response(JSON.stringify(stationList));
    if (u.includes("/harcon.json")) return new Response(JSON.stringify(harconBody));
    if (u.includes("/datums.json")) return new Response(JSON.stringify(datums));
    return new Response("", { status: 404 });
  }) as typeof fetch;
  try {
    const gap = await (await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env)).json();
    assert.equal(gap.station, null);
    assert.equal(gap.km, null); // unchanged for app 1.2.0
    assert.equal(gap.status, "no_constituents");
    assert.equal(gap.nearest.id, "9414290");
    assert.ok(gap.nearest.km < 40);
    assert.equal(ttls.get("tide:9q8zh"), 86_400);

    const inland = await (await worker.fetch(new Request("https://x/tide?gh=9qdc4"), env)).json();
    assert.equal(inland.station, null);
    assert.equal(inland.status, "none_in_range");
    assert.equal("nearest" in inland, false);
    assert.equal(ttls.get("tide:9qdc4"), 30 * 86_400);

    store.delete("tide:9q8zh");
    harconBody = harcon;
    const ok = await (await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env)).json();
    assert.equal(ok.status, "ok");
    assert.equal(ok.station.id, "9414290");
    assert.ok(ok.km < 40);
    assert.equal(ttls.get("tide:9q8zh"), 30 * 86_400);
  } finally {
    globalThis.fetch = realFetch;
  }
});

test("worker /tide: a station without datums gives way only to a complete one beside it", async () => {
  let store = new Map<string, string>();
  const env = {
    WX_CACHE: { get: async (k: string) => store.get(k) ?? null, put: async (k: string, v: string) => void store.set(k, v) },
    WEATHERKIT_TEAM_ID: "T",
    WEATHERKIT_SERVICE_ID: "S",
    WEATHERKIT_KEY_ID: "K",
    WEATHERKIT_PRIVATE_KEY: "",
  };
  // One without a mean level, a complete one about 2 km on, and the far ones of the list.
  const beside = { stations: [...stationList.stations, { id: "beside", name: "Beside", lat: 37.79, lng: -122.4659 }] };
  let list: unknown = beside;
  let withDatums = ["beside", "9414750"];
  let brokenId = "";
  let throws = false;
  const realFetch = globalThis.fetch;
  globalThis.fetch = (async (input: any) => {
    const u = String(input);
    if (u.includes("stations.json")) return new Response(JSON.stringify(list));
    if (throws && u.includes(brokenId)) throw new Error("timeout");
    if (brokenId && u.includes(brokenId)) return new Response("down", { status: 503 });
    if (u.includes("/harcon.json")) return new Response(JSON.stringify(harcon));
    return new Response(JSON.stringify(withDatums.some((id) => u.includes(id)) ? datums : { datums: null }));
  }) as typeof fetch;
  try {
    const next = await (await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env)).json();
    assert.equal(next.station.id, "beside");
    assert.ok(next.station.meanLevel > 0);
    // The neighbour does not answer: the first station is served all the same.
    store = new Map();
    brokenId = "beside";
    const alone = await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env);
    assert.equal(alone.status, 200);
    assert.equal((await alone.json()).station.id, "9414290");
    store = new Map();
    throws = true;
    const slow = await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env);
    assert.equal(slow.status, 200);
    assert.equal((await slow.json()).station.id, "9414290");
    throws = false;
    // Complete, but in another bay: its times would be wrong here.
    store = new Map();
    brokenId = "";
    list = stationList;
    withDatums = ["9414750"];
    const only = await (await worker.fetch(new Request("https://x/tide?gh=9q8zh"), env)).json();
    assert.equal(only.station.id, "9414290", "the nearest, for its times");
    assert.equal(only.status, "ok");
  } finally {
    globalThis.fetch = realFetch;
  }
});
