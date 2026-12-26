/**
 * Opt-in trip sharing. The app sends a finished trip only after the angler switched sharing
 * on: no name, account, exact place, date or notes. What arrives is checked field by field and
 * rebuilt from the known fields, so nothing else can ride along into storage.
 */
import { isGeohash5 } from "./lib.ts";

export const WATERS = ["warmFreshwater", "coldFreshwater", "inshoreSalt", "offshore"] as const;
export const SPECIES = [
  // BEGIN GENERATED species (tools/fishguide/build.py)
  "largemouthBass", "walleye", "northernPike", "rainbowTrout", "crucianCarp", "commonCarp",
  "europeanPerch", "commonBream", "general", "europeanSeaBass", "atlanticCod", "atlanticMackerel",
  "seaTrout", "flounder", "stripedBass", "redDrum", "smallmouthBass", "muskellunge",
  "yellowPerch", "bluegill", "blackCrappie", "channelCatfish", "blueCatfish", "flatheadCatfish",
  "brownTrout", "brookTrout", "lakeTrout", "chinookSalmon", "cohoSalmon", "whiteBass",
  "zander", "tench", "roach", "rudd", "chub", "barbel",
  "ide", "asp", "welsCatfish", "grayling", "atlanticSalmon", "arcticChar",
  "burbot", "murrayCod", "goldenPerch", "australianBass", "barramundi", "pollack",
  "saithe", "plaice", "giltheadBream", "garfish", "ballanWrasse", "whiting",
  "spottedSeatrout", "snook", "tarpon", "bluefish", "summerFlounder", "blackSeaBass",
  "sheepshead", "redSnapper", "kingMackerel", "mahiMahi", "yellowfinTuna", "australasianSnapper",
  "duskyFlathead", "yellowfinBream", "kingGeorgeWhiting", "yellowtailKingfish", "japaneseSeabass", "redSeabream",
  "blackSeabream", "largeheadHairtail", "japaneseHorseMackerel", "japaneseAmberjack", "japaneseSpanishMackerel", "oliveFlounder",
  "orangeSpottedGrouper", "mangroveJack", "narrowBarredMackerel", "cobia", "giantTrevally", "talangQueenfish",
  "sailfish", "wahoo", "skipjackTuna", "greaterAmberjack", "bonefish", "permit",
  "greatBarracuda", "roosterfish", "coralTrout", "mulloway", "australianSalmon", "silverTrevally",
  "blackBream", "grassCarp", "stripedSnakehead", "northernSnakehead", "giantSnakehead", "goldenMahseer",
  "rohu", "catla", "mandarinFish", "taimen", "amurPike", "lenok",
  "ayu", "whiteSpottedChar", "masuSalmon", "gibelCarp", "amurCatfish", "crevalleJack",
  "leerfish", "galjoen", "whitemouthCroaker", "fineFlounder", "corvinaDrum", "turbot",
  "horseMackerel", "mediterraneanHorseMackerel", "redMullet", "goldenGreyMullet", "flatheadGreyMullet", "roundGoby",
  "ponticShad", "atlanticBonito", "commonDentex", "whiteSeabream", "meagre", "haddock",
  "ling", "atlanticHalibut", "commonDab", "pacificHalibut", "lingcod", "pinkSalmon",
  "sockeyeSalmon", "chumSalmon", "californiaHalibut", "kelpBass", "pacificCod", "nileTilapia",
  "nilePerch", "africanTigerfish", "sharptoothCatfish", "smallmouthYellowfish", "mozambiqueTilapia", "peacockBass",
  "goldenDorado", "pacu", "redBelliedPiranha", "spottedSorubim", "tambaqui", "trahira",
  "pejerrey", "arapaima",
  // END GENERATED species
] as const;
export const WATER_SOURCES = ["measured", "satellite", "modelled"] as const;
/** Scoring models the app can name (`Forecaster.modelID`); version 1 payloads were all "prior-1". */
export const MODELS = ["prior-1"] as const;

/** Largest request body accepted, bytes. A 24-hour trip is about 3 kB. */
export const MAX_BODY = 8192;
export const MAX_SLICES = 24;

export interface Slice {
  hours: number;
  catches: number;
  /** Unweighted factor scores: light, thermal, wind, pressure, solunar, tide. */
  z: number[];
}

export interface SharedTrip {
  /** Stored shape; version 1 payloads (app 1.2) are stored as version 2 with model "prior-1". */
  v: 2;
  /** Random id made on the phone, replaced whenever the angler deletes what they shared. */
  angler: string;
  /** Geohash-5 cell (about 5 km), never the spot itself. */
  gh: string;
  month: number;
  water: string;
  species: string;
  waterTempC: number | null;
  waterSource: string | null;
  hasBank: boolean;
  hasTideStation: boolean;
  /** Every fish was logged within two minutes: probably entered at the end, not as caught. */
  burst: boolean;
  slices: Slice[];
  /** The scoring model the slices came from. */
  model: string;
  /** Whether the angler chose the time because of the forecast; null when not answered. */
  planned: boolean | null;
}

export const isAngler = (s: unknown): s is string => typeof s === "string" && /^[0-9a-f]{16}$/.test(s);

const num = (x: unknown, lo: number, hi: number): x is number =>
  typeof x === "number" && Number.isFinite(x) && x >= lo && x <= hi;
const round = (x: number) => Math.round(x * 1000) / 1000;

/** The trip rebuilt from its known fields, or null when anything is off. */
export function parseTrip(body: unknown): SharedTrip | null {
  if (typeof body !== "object" || body === null || Array.isArray(body)) return null;
  const b = body as Record<string, unknown>;
  if ((b.v !== 1 && b.v !== 2) || !isAngler(b.angler) || !isGeohash5(b.gh as string | null)) return null;
  // Version 1 (app 1.2) has neither field; version 2 names a known model and may answer `planned`.
  let model: string = "prior-1";
  let planned: boolean | null = null;
  if (b.v === 1) {
    if (b.model !== undefined || b.planned !== undefined) return null;
  } else {
    if (!(MODELS as readonly unknown[]).includes(b.model)) return null;
    model = b.model as string;
    const p = b.planned ?? null;
    if (p !== null && typeof p !== "boolean") return null;
    planned = p;
  }
  if (!num(b.month, 1, 12) || !Number.isInteger(b.month)) return null;
  if (!(WATERS as readonly unknown[]).includes(b.water) || !(SPECIES as readonly unknown[]).includes(b.species)) return null;
  const temp = b.waterTempC ?? null;
  if (temp !== null && !num(temp, -3, 40)) return null;
  const source = b.waterSource ?? null;
  if (source !== null && !(WATER_SOURCES as readonly unknown[]).includes(source)) return null;
  if ((temp === null) !== (source === null)) return null;
  if (typeof b.hasBank !== "boolean" || typeof b.hasTideStation !== "boolean" || typeof b.burst !== "boolean") return null;
  if (!Array.isArray(b.slices) || b.slices.length < 1 || b.slices.length > MAX_SLICES) return null;

  const slices: Slice[] = [];
  let hours = 0;
  let catches = 0;
  for (const raw of b.slices) {
    if (typeof raw !== "object" || raw === null) return null;
    const s = raw as Record<string, unknown>;
    if (!num(s.hours, 1e-6, 1.001) || !num(s.catches, 0, 500) || !Number.isInteger(s.catches)) return null;
    if (!Array.isArray(s.z) || s.z.length !== 6 || !s.z.every((z) => num(z, -2, 2))) return null;
    hours += s.hours;
    catches += s.catches;
    slices.push({ hours: round(s.hours), catches: s.catches, z: (s.z as number[]).map(round) });
  }
  // Under a quarter of an hour is a mis-tap; a full day is a trip nobody ended.
  if (hours < 0.25 || hours > 24.01 || catches > 500) return null;

  return {
    v: 2,
    angler: b.angler,
    gh: b.gh as string,
    month: b.month,
    water: b.water as string,
    species: b.species as string,
    waterTempC: temp === null ? null : round(temp as number),
    waterSource: source as string | null,
    hasBank: b.hasBank,
    hasTideStation: b.hasTideStation,
    burst: b.burst,
    slices,
    model,
    planned,
  };
}

export const totals = (trip: SharedTrip) => ({
  hours: round(trip.slices.reduce((sum, s) => sum + s.hours, 0)),
  catches: trip.slices.reduce((sum, s) => sum + s.catches, 0),
});

/** Hex SHA-256 of the stored payload: the same trip sent twice (a retry) is stored once. */
export async function digest(payload: string): Promise<string> {
  const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(payload));
  return [...new Uint8Array(hash)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
