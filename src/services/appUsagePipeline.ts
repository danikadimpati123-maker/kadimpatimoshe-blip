import { update } from "firebase/database";
import { norm, pathRef, pushData, watchData } from "./rtdb";

export interface AppUsageEntry {
  id: string;
  packageName: string;
  appName: string;
  category: string;
  hoursUsed: number;
  durationText: string;
  duration?: string | number;
  color: string;
  icon?: string;
  lastUsed: number;
  timestamp: number;
}

export type AppUsageInput = Partial<AppUsageEntry> & {
  packageName: string;
  durationMs?: number;
};

type RawAppUsageRecord = Partial<Record<keyof AppUsageEntry, unknown>>;

const DEFAULT_COLOR = "#6366F1";
const DEFAULT_CATEGORY = "General";
const SECONDS_MAX = 99_999_999_999;

const formatDurationFromMs = (ms: number): string => {
  const totalMins = Math.max(0, Math.round(ms / 60000));
  const h = Math.floor(totalMins / 60);
  const m = totalMins % 60;
  return h > 0 ? `${h}h ${m}m` : `${m}m`;
};

const safeKey = (pkg: string): string =>
  (pkg || "unknown_app").trim().replace(/[.#$[\]/]/g, "_");

const toFiniteNumber = (val: unknown, fallback = 0): number => {
  if (typeof val === "number") return Number.isFinite(val) ? val : fallback;
  if (typeof val === "string" && val.trim() !== "") {
    const parsed = Number(val);
    return Number.isFinite(parsed) ? parsed : fallback;
  }
  return fallback;
};

const normalizeMs = (raw: number): number => {
  if (!Number.isFinite(raw) || raw <= 0) return 0;
  return raw <= SECONDS_MAX ? Math.round(raw * 1000) : Math.round(raw);
};

const toCleanText = (val: unknown): string | undefined => {
  if (typeof val !== "string") return undefined;
  const trimmed = val.trim();
  return trimmed.length > 0 ? trimmed : undefined;
};

const normalizeUsageItem = (
  raw: RawAppUsageRecord,
  idx: number
): AppUsageEntry | null => {
  const pkg = toCleanText(raw.packageName) || toCleanText(raw.id);
  const appName = toCleanText(raw.appName) || pkg;
  if (!pkg && !appName) return null;

  const resolvedPkg = pkg || safeKey(appName || `app_${idx}`);
  const hoursUsed = Math.max(0, toFiniteNumber(raw.hoursUsed, 0));
  const ms = hoursUsed * 3600000;
  const normTs = normalizeMs(toFiniteNumber(raw.timestamp, 0));
  const normLastUsed = normalizeMs(toFiniteNumber(raw.lastUsed, 0));
  const fallbackTs = normTs || normLastUsed;

  const durationText = toCleanText(raw.durationText) || formatDurationFromMs(ms);

  return {
    id: toCleanText(raw.id) || safeKey(resolvedPkg),
    packageName: resolvedPkg,
    appName: appName || resolvedPkg,
    category: toCleanText(raw.category) || DEFAULT_CATEGORY,
    hoursUsed,
    durationText,
    duration: durationText,
    color: toCleanText(raw.color) || DEFAULT_COLOR,
    icon: toCleanText(raw.icon),
    lastUsed: normLastUsed || fallbackTs,
    timestamp: normTs || fallbackTs,
  };
};

export const pushAppUsageEntry = (
  code: string,
  entry: AppUsageInput
): Promise<void> => {
  const c = norm(code);
  const pkg = toCleanText(entry?.packageName);
  if (!c || !pkg) return Promise.resolve();

  const now = Date.now();
  const ms =
    typeof entry.durationMs === "number" &&
    Number.isFinite(entry.durationMs) &&
    entry.durationMs >= 0
      ? entry.durationMs
      : Math.max(0, toFiniteNumber(entry.hoursUsed, 0)) * 3600000;

  const hoursUsed = Number((ms / 3600000).toFixed(2));
  const id = safeKey(pkg);
  const lastUsedMs = normalizeMs(toFiniteNumber(entry.lastUsed, now)) || now;
  const durationText = toCleanText(entry.durationText) || formatDurationFromMs(ms);

  const item: AppUsageEntry = {
    id,
    packageName: pkg,
    appName: toCleanText(entry.appName) || pkg.split(".").pop() || pkg,
    category: toCleanText(entry.category) || DEFAULT_CATEGORY,
    hoursUsed,
    durationText,
    duration: durationText,
    color: toCleanText(entry.color) || DEFAULT_COLOR,
    icon: toCleanText(entry.icon) || "",
    lastUsed: lastUsedMs,
    timestamp: now,
  };

  return pushData(c, `appUsage/${id}`, item);
};

export const watchAppUsage = (
  code: string,
  onNext: (list: AppUsageEntry[]) => void
): (() => void) => {
  const c = norm(code);
  if (!c) return () => {};

  return watchData(c, "appUsage", (val: unknown) => {
    const entries: RawAppUsageRecord[] = Array.isArray(val)
      ? (val as RawAppUsageRecord[])
      : val && typeof val === "object"
      ? (Object.values(val) as RawAppUsageRecord[])
      : [];

    const subscribedList: AppUsageEntry[] = entries
      .map((item, idx) =>
        item && typeof item === "object" ? normalizeUsageItem(item, idx) : null
      )
      .filter((item): item is AppUsageEntry => item !== null)
      .sort((a, b) => b.hoursUsed - a.hoursUsed);

    onNext(subscribedList);
  });
};

export const clearAppUsage = (code: string): Promise<void> => {
  const c = norm(code);
  if (!c) return Promise.resolve();
  return update(pathRef(c), { appUsage: null }).catch(() => {});
};
