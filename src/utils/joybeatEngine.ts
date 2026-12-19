export type ConnectionType = 'BLUETOOTH' | 'WIRED';
export type SignalBucket = 'Strong' | 'Fair' | 'Weak' | 'Unavailable';
export type DropReasonProxy = 'weak_signal_drop' | 'abrupt_drop' | 'interrupted_recovery' | 'unknown';

export const STRONG_MIN_DBM = -65;
export const FAIR_MIN_DBM = -77;
export const WEAK_MAX_DBM = -78;
export const TREND_DELTA_THRESHOLD_DBM = 3;
export const HIGH_VOLUME_THRESHOLD_PCT = 75;
export const RETENTION_WINDOW_MS = 48 * 60 * 60 * 1000;

export const KEY_ZEB_THUNDER = 'zeb_thunder';
export const KEY_NORD_BUDS = 'nord_buds_3r';
export const KEY_MAKPOWER = 'makpower';
export const KEY_UNKNOWN = 'unknown';

export const WIRED_NO_RF_LABEL = 'Wired connection (no RF signal)';
export const TREND_UNAVAILABLE = 'Signal data not available';

export interface PreviewDevice {
  deviceKey: string;
  displayName: string;
  macAddress: string;
  connectionType: ConnectionType;
  imageUrl: string | null;
  isVector: boolean;
  lastBatteryPct: number | null;
  lastHasMic: boolean;
}

export interface PreviewSession {
  id: number;
  deviceKey: string;
  deviceName: string;
  deviceMac: string;
  connectionType: ConnectionType;
  isKnown: boolean;
  startMs: number;
  endMs: number | null;
  durationMs: number;
  disconnectCount: number;
  avgVolumePct: number;
  maxVolumePct: number;
  batteryPct: number | null;
  hasMic: boolean;
  minRssiDbm: number | null;
  avgRssiDbm: number | null;
  maxRssiDbm: number | null;
  lastRssiDbm: number | null;
  rssiSum: number;
  rssiSamples: number;
  weakSignalEvents: number;
  proximityTrend: string;
  disconnectReasonProxy: DropReasonProxy;
}

export interface MatchOutcome {
  device: PreviewDevice;
  isUnknown: boolean;
  autoBoundMac: boolean;
  matchedBy: 'name' | 'mac' | 'none';
  updatedDevices: PreviewDevice[];
}

export function createInitialKnownDevices(): PreviewDevice[] {
  return [
    {
      deviceKey: KEY_ZEB_THUNDER,
      displayName: 'Zebronics Zeb-Thunder',
      macAddress: '',
      connectionType: 'BLUETOOTH',
      imageUrl: '/assets/cutouts/ic_device_zeb_thunder.png',
      isVector: false,
      lastBatteryPct: null,
      lastHasMic: false,
    },
    {
      deviceKey: KEY_NORD_BUDS,
      displayName: 'OnePlus Nord Buds 3r',
      macAddress: '',
      connectionType: 'BLUETOOTH',
      imageUrl: '/assets/cutouts/ic_device_nord_buds.png',
      isVector: false,
      lastBatteryPct: null,
      lastHasMic: false,
    },
    {
      deviceKey: KEY_MAKPOWER,
      displayName: 'Makpower Earphone',
      macAddress: '',
      connectionType: 'WIRED',
      imageUrl: null,
      isVector: true,
      lastBatteryPct: null,
      lastHasMic: false,
    },
  ];
}

export function formatDuration(durationMs: number): string {
  const totalSec = Math.max(0, Math.floor(durationMs / 1000));
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  const s = totalSec % 60;
  if (h > 0) return `${h}h ${String(m).padStart(2, '0')}m`;
  if (m > 0) return `${m}m ${String(s).padStart(2, '0')}s`;
  return `${s} sec`;
}

export function formatTimestamp(ms: number): string {
  return new Date(ms).toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  });
}

export function scoreFromRssi(rssiDbm: number): number {
  const clamped = Math.min(-40, Math.max(-100, rssiDbm));
  return Math.min(100, Math.max(0, Math.floor(((clamped + 100) * 100) / 60)));
}

export function bucketFromRssi(rssiDbm: number): SignalBucket {
  if (rssiDbm >= STRONG_MIN_DBM) return 'Strong';
  if (rssiDbm >= FAIR_MIN_DBM) return 'Fair';
  return 'Weak';
}

export function computeProximityTrend(recentSamples: number[]): string {
  if (recentSamples.length === 0) return TREND_UNAVAILABLE;
  if (recentSamples.length === 1) return 'Steady';
  const latest = recentSamples[recentSamples.length - 1];
  const earlier = recentSamples.slice(0, -1);
  const earlierAvg = earlier.reduce((acc, v) => acc + v, 0) / earlier.length;
  const delta = latest - earlierAvg;
  if (delta >= TREND_DELTA_THRESHOLD_DBM) return 'Getting closer';
  if (delta <= -TREND_DELTA_THRESHOLD_DBM) return 'Moving away';
  return 'Steady';
}

export function classifyDisconnectReason(
  lastRssiDbm: number | null,
  weakSignalEvents: number,
): DropReasonProxy {
  if (lastRssiDbm === null) return 'unknown';
  if (lastRssiDbm <= WEAK_MAX_DBM || (weakSignalEvents > 0 && lastRssiDbm <= -72)) {
    return 'weak_signal_drop';
  }
  return 'abrupt_drop';
}

export function formatSignalLabel(rssiDbm: number | null): string {
  if (rssiDbm === null) return TREND_UNAVAILABLE;
  return `Signal: ${bucketFromRssi(rssiDbm)} (${scoreFromRssi(rssiDbm)}%)`;
}

export function formatSignalWithTrend(rssiDbm: number | null, trend?: string | null): string {
  if (rssiDbm === null) return TREND_UNAVAILABLE;
  const base = formatSignalLabel(rssiDbm);
  if (trend && trend.trim().length > 0 && trend !== TREND_UNAVAILABLE) {
    return `${base} · ${trend}`;
  }
  return base;
}

export function formatDropReasonLabel(reason: DropReasonProxy | null): string {
  if (reason === 'weak_signal_drop') return 'Weak before drop';
  if (reason === 'abrupt_drop') return 'Sudden disconnect';
  if (reason === 'interrupted_recovery') return 'Ended on restart';
  return TREND_UNAVAILABLE;
}

/**
 * Exact TypeScript mirror of AudioLogDb.matchBluetoothDevice(name, mac, autoBindMac).
 */
export function matchBluetoothDevice(
  knownDevices: PreviewDevice[],
  rawNameInput: string,
  rawMacInput: string,
  autoBindMac: boolean,
): MatchOutcome {
  const knownBt = knownDevices.filter((d) => d.connectionType === 'BLUETOOTH');
  const rawName = rawNameInput.trim();
  const normalizedName = rawName.toLowerCase();
  const normalizedMac = rawMacInput.trim().toUpperCase();

  let matched: PreviewDevice | undefined;
  let matchedBy: 'name' | 'mac' | 'none' = 'none';

  if (normalizedName.length > 0) {
    if (
      normalizedName.includes('zeb-thunder') ||
      normalizedName.includes('zebronics') ||
      normalizedName.includes('thunder')
    ) {
      matched = knownBt.find((d) => d.deviceKey === KEY_ZEB_THUNDER);
    } else if (
      normalizedName.includes('buds 3 pro') ||
      normalizedName.includes('nord buds 3r') ||
      normalizedName.includes('nord buds') ||
      normalizedName.includes('oneplus')
    ) {
      matched = knownBt.find((d) => d.deviceKey === KEY_NORD_BUDS);
    } else {
      matched = knownBt.find((d) => normalizedName.includes(d.displayName.toLowerCase()));
    }
    if (matched) matchedBy = 'name';
  }

  let updatedDevices = knownDevices;
  let autoBoundMac = false;

  if (matched && autoBindMac && matched.macAddress === '' && normalizedMac.length > 0) {
    const targetKey = matched.deviceKey;
    updatedDevices = knownDevices.map((d) =>
      d.deviceKey === targetKey ? { ...d, macAddress: normalizedMac } : d,
    );
    matched = { ...matched, macAddress: normalizedMac };
    autoBoundMac = true;
  }

  if (!matched && normalizedMac.length > 0) {
    matched = knownBt.find(
      (d) => d.macAddress.length > 0 && d.macAddress.toUpperCase() === normalizedMac,
    );
    if (matched) matchedBy = 'mac';
  }

  if (matched) {
    return {
      device: matched,
      isUnknown: false,
      autoBoundMac,
      matchedBy,
      updatedDevices,
    };
  }

  return {
    device: {
      deviceKey: KEY_UNKNOWN,
      displayName: rawName.length > 0 ? rawName : 'Unknown Bluetooth device',
      macAddress: normalizedMac,
      connectionType: 'BLUETOOTH',
      imageUrl: null,
      isVector: true,
      lastBatteryPct: null,
      lastHasMic: false,
    },
    isUnknown: true,
    autoBoundMac: false,
    matchedBy: 'none',
    updatedDevices: knownDevices,
  };
}
