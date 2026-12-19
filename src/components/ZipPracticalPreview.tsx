import { useEffect, useMemo, useRef, useState } from 'react';
import { ChevronRight, Folder, FileCode2, FileImage, RotateCcw } from 'lucide-react';
import { PROJECT_FILES, TRANSPARENT_PNG_ASSETS } from '../data/projectBundle';
import {
  bucketFromRssi,
  classifyDisconnectReason,
  computeProximityTrend,
  createInitialKnownDevices,
  formatDropReasonLabel,
  formatDuration,
  formatSignalLabel,
  formatSignalWithTrend,
  formatTimestamp,
  HIGH_VOLUME_THRESHOLD_PCT,
  KEY_MAKPOWER,
  KEY_NORD_BUDS,
  KEY_UNKNOWN,
  KEY_ZEB_THUNDER,
  matchBluetoothDevice,
  RETENTION_WINDOW_MS,
  scoreFromRssi,
  TREND_UNAVAILABLE,
  WIRED_NO_RF_LABEL,
  type DropReasonProxy,
  type MatchOutcome,
  type PreviewDevice,
  type PreviewSession,
} from '../utils/joybeatEngine';

interface ZipPracticalPreviewProps {
  onSelectSourceFile: (path: string) => void;
}

type PhoneTab = 'overview' | 'devices' | 'logs' | 'permissions';
type InspectorTab = 'events' | 'matcher' | 'tree';

interface OverlayState {
  id: number;
  device: PreviewDevice;
  isConnected: boolean;
  isTestPreview: boolean;
  isUnknown: boolean;
  sessionDurationMs: number;
  todayDurationMs: number;
  currentVolumePct: number;
  avgVolumePct: number;
  maxVolumePct: number;
  disconnectCount: number;
  batteryPct: number | null;
  hasMic: boolean;
  lastRssiDbm: number | null;
  proximityTrend: string;
  disconnectReasonProxy: DropReasonProxy;
}

interface TreeEntry {
  path: string;
  name: string;
  folder: string;
  meta: string;
  selectablePath: string | null;
}

const AUTO_DISMISS_MS = 6000;
const MAX_TREND_SAMPLES = 4;

/** Exact inline SVG mirror of res/drawable/ic_device_makpower_premium.xml */
function MakpowerPremiumVector({ className = 'w-36 h-36' }: { className?: string }) {
  return (
    <svg viewBox="0 0 180 180" className={className} role="img" aria-label="Makpower Earphone">
      <circle cx="90" cy="90" r="64" fill="#E6F4F2" fillOpacity="0.55" />
      <path d="M56,74 C56,102 74,110 90,118" fill="none" stroke="#0F172A" strokeWidth="4.5" strokeLinecap="round" />
      <path d="M124,74 C124,102 106,110 90,118" fill="none" stroke="#0F172A" strokeWidth="4.5" strokeLinecap="round" />
      <path d="M90,118 L90,136" fill="none" stroke="#0F172A" strokeWidth="5" strokeLinecap="round" />
      <path d="M84,114 L96,114 L94,124 L86,124 Z" fill="#0F766E" />
      <path d="M111,88 L121,92 L117,104 L107,100 Z" fill="#0F766E" />
      <circle cx="114" cy="95.8" r="1.8" fill="#FFFFFF" />
      <path d="M43,54 C43,45 50,40 58,40 C65,40 70,46 70,54 L70,66 C70,73 64,77 56,77 C48,77 43,72 43,65 Z" fill="#0F172A" />
      <rect x="49" y="50" width="13" height="17" fill="#0F766E" />
      <path d="M36,53 C36,48 40,46 44,47 L44,69 C40,70 36,68 36,63 Z" fill="#334155" />
      <path d="M137,54 C137,45 130,40 122,40 C115,40 110,46 110,54 L110,66 C110,73 116,77 124,77 C132,77 137,72 137,65 Z" fill="#0F172A" />
      <rect x="118" y="50" width="13" height="17" fill="#0F766E" />
      <path d="M144,53 C144,48 140,46 136,47 L136,69 C140,70 144,68 144,63 Z" fill="#334155" />
      <rect x="85" y="134" width="10" height="12" fill="#334155" />
      <rect x="88" y="146" width="4" height="12" fill="#64748B" />
      <rect x="88" y="150" width="4" height="1.5" fill="#0F172A" />
      <rect x="88" y="154" width="4" height="1.5" fill="#0F172A" />
    </svg>
  );
}

/** Exact inline SVG mirror of res/drawable/ic_device_unknown_animated.xml */
function UnknownAnimatedVector() {
  return (
    <svg viewBox="0 0 180 180" className="w-36 h-36 anim-unknown-pop" role="img" aria-label="Unknown Device">
      <g className="anim-unknown-outer">
        <circle cx="90" cy="90" r="68" fill="none" stroke="#9A3412" strokeWidth="3" strokeOpacity="0.35" />
      </g>
      <g className="anim-unknown-inner">
        <circle cx="90" cy="90" r="48" fill="none" stroke="#C2410C" strokeWidth="3" strokeOpacity="0.55" />
      </g>
      <circle cx="90" cy="90" r="36" fill="#FFEDD5" />
      <path
        d="M79,78 C79,70 84,66 90,66 C96,66 101,70 101,76 C101,82 96,85 92,88 C90,89.5 90,91 90,95"
        fill="none"
        stroke="#9A3412"
        strokeWidth="6"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <circle cx="90" cy="104" r="4" fill="#9A3412" />
    </svg>
  );
}

export function ZipPracticalPreview({ onSelectSourceFile }: ZipPracticalPreviewProps) {
  const [phoneTab, setPhoneTab] = useState<PhoneTab>('overview');
  const [inspectorTab, setInspectorTab] = useState<InspectorTab>('events');

  // Preview state starts cleanly empty — zero fake preloaded stats
  const [knownDevices, setKnownDevices] = useState<PreviewDevice[]>(createInitialKnownDevices);
  const [sessions, setSessions] = useState<PreviewSession[]>([]);
  const [activeKey, setActiveKey] = useState<string | null>(null);
  const [activeBtKey, setActiveBtKey] = useState<string | null>(null);
  const [recentRssiSamples, setRecentRssiSamples] = useState<number[]>([]);
  const [serviceRunning, setServiceRunning] = useState(false);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [lifecycleNote, setLifecycleNote] = useState<string | null>(null);

  // Permissions preview toggles
  const [permOverlay, setPermOverlay] = useState(true);
  const [permBluetooth, setPermBluetooth] = useState(true);
  const [permNotif, setPermNotif] = useState(true);

  // Trigger parameters
  const [batteryAvailable, setBatteryAvailable] = useState(true);
  const [batteryValue, setBatteryValue] = useState(82);
  const [rssiAvailable, setRssiAvailable] = useState(true);
  const [rssiValue, setRssiValue] = useState(-62);
  const [volumePct, setVolumePct] = useState(55);
  const [wiredHasMic, setWiredHasMic] = useState(true);

  // Device Matcher inputs
  const [matcherName, setMatcherName] = useState('Zeb-Thunder');
  const [matcherMac, setMatcherMac] = useState('41:42:9A:00:11:22');
  const [autoBindEnabled, setAutoBindEnabled] = useState(true);
  const [lastMatch, setLastMatch] = useState<MatchOutcome | null>(null);

  // ZIP Contents tree state
  const [expandedFolders, setExpandedFolders] = useState<Record<string, boolean>>({
    'app/src/main/java/com/joybeat/app': true,
    'app/src/main/res/drawable': true,
    'app/src/main/res/anim': true,
    'app/src/main/res/layout': true,
  });

  // Active overlay popup
  const [overlay, setOverlay] = useState<OverlayState | null>(null);
  const dismissTimerRef = useRef<number | null>(null);
  const nextSessionIdRef = useRef(1);
  const nextOverlayIdRef = useRef(1);

  const hasOpenSession = sessions.some((s) => s.endMs === null);

  useEffect(() => {
    if (!hasOpenSession) return;
    const id = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, [hasOpenSession]);

  useEffect(() => {
    return () => {
      if (dismissTimerRef.current !== null) window.clearTimeout(dismissTimerRef.current);
    };
  }, []);

  const dismissOverlay = () => {
    if (dismissTimerRef.current !== null) {
      window.clearTimeout(dismissTimerRef.current);
      dismissTimerRef.current = null;
    }
    setOverlay(null);
  };

  const showOverlay = (data: Omit<OverlayState, 'id'>) => {
    if (!permOverlay) {
      setPhoneTab('permissions');
      return;
    }
    if (dismissTimerRef.current !== null) window.clearTimeout(dismissTimerRef.current);
    setOverlay({ ...data, id: nextOverlayIdRef.current++ });
    dismissTimerRef.current = window.setTimeout(() => {
      setOverlay(null);
      dismissTimerRef.current = null;
    }, AUTO_DISMISS_MS);
  };

  const computeDeviceAgg = (list: PreviewSession[], key: string, ts: number) => {
    let todayMs = 0;
    let totalMs = 0;
    let volSum = 0;
    let volCount = 0;
    let maxVol = 0;
    let disconnects = 0;
    let lastRssi: number | null = null;
    let lastTrend = TREND_UNAVAILABLE;
    let weakDrops = 0;
    let abruptDrops = 0;
    for (const s of list) {
      if (s.deviceKey !== key) continue;
      const dur = s.endMs === null ? Math.max(0, ts - s.startMs) : s.durationMs;
      totalMs += dur;
      todayMs += dur;
      disconnects += s.disconnectCount;
      if (s.avgVolumePct > 0) {
        volSum += s.avgVolumePct;
        volCount += 1;
      }
      if (s.maxVolumePct > maxVol) maxVol = s.maxVolumePct;
      if (lastRssi === null && s.lastRssiDbm !== null) {
        lastRssi = s.lastRssiDbm;
        lastTrend = s.proximityTrend;
      }
      if (s.disconnectReasonProxy === 'weak_signal_drop') weakDrops += 1;
      if (s.disconnectReasonProxy === 'abrupt_drop') abruptDrops += 1;
    }
    return {
      todayDurationMs: todayMs,
      totalDurationMs: totalMs,
      avgVolumePct: volCount > 0 ? Math.floor(volSum / volCount) : 0,
      maxVolumePct: maxVol,
      totalDisconnects: disconnects,
      lastRssiDbm: lastRssi,
      lastProximityTrend: lastTrend,
      weakDrops,
      abruptDrops,
    };
  };

  const overallMetrics = useMemo(() => {
    let todayMs = 0;
    let disconnects = 0;
    let volSum = 0;
    let volCount = 0;
    let highVolSessions = 0;
    let lastRssi: number | null = null;
    let lastTrend = TREND_UNAVAILABLE;
    let weakSignalDrops = 0;
    let abruptDrops = 0;
    let unknownSessionCount = 0;
    const perKnownTotals = new Map<string, { name: string; totalMs: number }>();

    for (const s of sessions) {
      if (!s.isKnown || s.deviceKey === KEY_UNKNOWN) {
        unknownSessionCount += 1;
        continue;
      }
      const dur = s.endMs === null ? Math.max(0, nowMs - s.startMs) : s.durationMs;
      todayMs += dur;
      disconnects += s.disconnectCount;
      if (s.avgVolumePct > 0) {
        volSum += s.avgVolumePct;
        volCount += 1;
      }
      if (s.maxVolumePct >= HIGH_VOLUME_THRESHOLD_PCT) highVolSessions += 1;
      if (lastRssi === null && s.lastRssiDbm !== null) {
        lastRssi = s.lastRssiDbm;
        lastTrend = s.proximityTrend;
      }
      if (s.disconnectReasonProxy === 'weak_signal_drop') weakSignalDrops += 1;
      if (s.disconnectReasonProxy === 'abrupt_drop') abruptDrops += 1;

      const knownName =
        knownDevices.find((d) => d.deviceKey === s.deviceKey)?.displayName ?? s.deviceName;
      const prev = perKnownTotals.get(s.deviceKey);
      perKnownTotals.set(s.deviceKey, {
        name: knownName,
        totalMs: (prev?.totalMs ?? 0) + dur,
      });
    }

    let mostUsed: { name: string; totalMs: number } | null = null;
    for (const entry of perKnownTotals.values()) {
      if (entry.totalMs > 0 && (!mostUsed || entry.totalMs > mostUsed.totalMs)) {
        mostUsed = entry;
      }
    }

    return {
      todayDurationMs: todayMs,
      totalDisconnects: disconnects,
      avgVolumePct: volCount > 0 ? Math.floor(volSum / volCount) : 0,
      highVolSessions,
      lastRssiDbm: lastRssi,
      lastSignalScorePct: lastRssi !== null ? scoreFromRssi(lastRssi) : null,
      lastProximityTrend: lastTrend,
      weakSignalDrops,
      abruptDrops,
      unknownSessionCount,
      mostUsed,
    };
  }, [sessions, nowMs, knownDevices]);

  const currentRssi = rssiAvailable ? rssiValue : null;
  const currentBattery = batteryAvailable ? batteryValue : null;

  const triggerTestOverlay = (deviceKey: string) => {
    const dev = knownDevices.find((d) => d.deviceKey === deviceKey);
    if (!dev) return;
    const agg = computeDeviceAgg(sessions, dev.deviceKey, Date.now());
    const open = sessions.find((s) => s.deviceKey === dev.deviceKey && s.endMs === null);
    showOverlay({
      device: dev,
      isConnected: true,
      isTestPreview: true,
      isUnknown: false,
      sessionDurationMs: open ? Math.max(0, Date.now() - open.startMs) : 0,
      todayDurationMs: agg.todayDurationMs,
      currentVolumePct: volumePct,
      avgVolumePct: agg.avgVolumePct,
      maxVolumePct: Math.max(agg.maxVolumePct, volumePct),
      disconnectCount: agg.totalDisconnects,
      batteryPct: dev.connectionType === 'BLUETOOTH' ? dev.lastBatteryPct : null,
      hasMic: dev.lastHasMic,
      lastRssiDbm: dev.connectionType === 'BLUETOOTH' ? agg.lastRssiDbm : null,
      proximityTrend: dev.connectionType === 'BLUETOOTH' ? agg.lastProximityTrend : WIRED_NO_RF_LABEL,
      disconnectReasonProxy: 'unknown',
    });
  };

  const simulateConnect = (targetKey: string, overrideName?: string, overrideMac?: string) => {
    const ts = Date.now();
    setNowMs(ts);
    setServiceRunning(true);
    setLifecycleNote(null);

    let device: PreviewDevice;
    let isUnknown = false;
    let workingDevices = knownDevices;

    if (targetKey === KEY_MAKPOWER) {
      const found = knownDevices.find((d) => d.deviceKey === KEY_MAKPOWER)!;
      device = { ...found, lastHasMic: wiredHasMic, lastBatteryPct: null };
      workingDevices = knownDevices.map((d) => (d.deviceKey === KEY_MAKPOWER ? device : d));
    } else if (targetKey === KEY_UNKNOWN) {
      const res = matchBluetoothDevice(
        knownDevices,
        overrideName ?? 'JBL Tune 510BT',
        overrideMac ?? 'A4:77:33:90:1B:4E',
        autoBindEnabled,
      );
      device = res.device;
      isUnknown = res.isUnknown;
      workingDevices = res.updatedDevices;
    } else {
      const found = knownDevices.find((d) => d.deviceKey === targetKey)!;
      device = { ...found, lastBatteryPct: currentBattery };
      workingDevices = knownDevices.map((d) => (d.deviceKey === targetKey ? device : d));
    }

    setKnownDevices(workingDevices);

    const isBt = device.connectionType === 'BLUETOOTH';
    const rssiVal = isBt ? currentRssi : null;
    const initSamples = rssiVal !== null ? [rssiVal] : [];
    const initTrend = isBt ? computeProximityTrend(initSamples) : WIRED_NO_RF_LABEL;
    if (isBt) {
      setActiveBtKey(device.deviceKey);
      setRecentRssiSamples(initSamples);
    }

    const closedPrev = sessions.map((s) => {
      if (s.deviceKey === device.deviceKey && s.endMs === null) {
        return {
          ...s,
          endMs: ts,
          durationMs: Math.max(0, ts - s.startMs),
          disconnectCount: 1,
          disconnectReasonProxy: classifyDisconnectReason(s.lastRssiDbm, s.weakSignalEvents),
        };
      }
      return s;
    });

    const newSession: PreviewSession = {
      id: nextSessionIdRef.current++,
      deviceKey: device.deviceKey,
      deviceName: device.displayName,
      deviceMac: device.macAddress,
      connectionType: device.connectionType,
      isKnown: !isUnknown,
      startMs: ts,
      endMs: null,
      durationMs: 0,
      disconnectCount: 0,
      avgVolumePct: volumePct,
      maxVolumePct: volumePct,
      batteryPct: isBt ? currentBattery : null,
      hasMic: !isBt ? wiredHasMic : false,
      minRssiDbm: rssiVal,
      avgRssiDbm: rssiVal,
      maxRssiDbm: rssiVal,
      lastRssiDbm: rssiVal,
      rssiSum: rssiVal ?? 0,
      rssiSamples: rssiVal !== null ? 1 : 0,
      weakSignalEvents: rssiVal !== null && rssiVal <= -78 ? 1 : 0,
      proximityTrend: initTrend,
      disconnectReasonProxy: 'unknown',
    };

    const nextSessions = [newSession, ...closedPrev];
    setSessions(nextSessions);
    setActiveKey(device.deviceKey);

    const agg = computeDeviceAgg(nextSessions, device.deviceKey, ts);
    showOverlay({
      device,
      isConnected: true,
      isTestPreview: false,
      isUnknown,
      sessionDurationMs: 0,
      todayDurationMs: agg.todayDurationMs,
      currentVolumePct: volumePct,
      avgVolumePct: agg.avgVolumePct,
      maxVolumePct: Math.max(agg.maxVolumePct, volumePct),
      disconnectCount: agg.totalDisconnects,
      batteryPct: isBt ? currentBattery : null,
      hasMic: !isBt ? wiredHasMic : false,
      lastRssiDbm: rssiVal,
      proximityTrend: initTrend,
      disconnectReasonProxy: 'unknown',
    });
  };

  const simulateRssiSample = () => {
    if (!activeBtKey || !rssiAvailable) {
      setLifecycleNote('Connect a Bluetooth device with RSSI enabled to record a sample.');
      return;
    }
    const nextSamples = [...recentRssiSamples, rssiValue].slice(-MAX_TREND_SAMPLES);
    const trend = computeProximityTrend(nextSamples);
    setRecentRssiSamples(nextSamples);

    setSessions((prev) =>
      prev.map((s) => {
        if (s.deviceKey === activeBtKey && s.endMs === null) {
          const newSum = s.rssiSum + rssiValue;
          const newCount = s.rssiSamples + 1;
          return {
            ...s,
            minRssiDbm: s.minRssiDbm !== null ? Math.min(s.minRssiDbm, rssiValue) : rssiValue,
            maxRssiDbm: s.maxRssiDbm !== null ? Math.max(s.maxRssiDbm, rssiValue) : rssiValue,
            avgRssiDbm: Math.round(newSum / newCount),
            lastRssiDbm: rssiValue,
            rssiSum: newSum,
            rssiSamples: newCount,
            weakSignalEvents: s.weakSignalEvents + (rssiValue <= -78 ? 1 : 0),
            proximityTrend: trend,
          };
        }
        return s;
      }),
    );
    setLifecycleNote(`Recorded ${rssiValue} dBm · Trend: ${trend}`);
  };

  const simulateDisconnect = (targetKey: string) => {
    const ts = Date.now();
    setNowMs(ts);
    const open = sessions.find((s) => s.deviceKey === targetKey && s.endMs === null);
    const known = knownDevices.find((d) => d.deviceKey === targetKey);
    const isUnknown = targetKey === KEY_UNKNOWN;

    const device: PreviewDevice =
      known ?? {
        deviceKey: KEY_UNKNOWN,
        displayName: open?.deviceName ?? 'Unknown Bluetooth device',
        macAddress: open?.deviceMac ?? '',
        connectionType: 'BLUETOOTH',
        imageUrl: null,
        isVector: true,
        lastBatteryPct: null,
        lastHasMic: false,
      };

    const isBt = device.connectionType === 'BLUETOOTH';
    const finalRssi = isBt ? currentRssi : null;
    const nextSamples =
      isBt && finalRssi !== null ? [...recentRssiSamples, finalRssi].slice(-MAX_TREND_SAMPLES) : recentRssiSamples;
    const finalTrend = isBt ? computeProximityTrend(nextSamples) : WIRED_NO_RF_LABEL;
    let durationMs = 0;
    let reason: DropReasonProxy = 'unknown';

    // Close + run rolling 48h purge
    const cutoffMs = ts - RETENTION_WINDOW_MS;
    const nextSessions = sessions
      .map((s) => {
        if (s.deviceKey === targetKey && s.endMs === null) {
          durationMs = Math.max(1000, ts - s.startMs);
          const weakEvents = s.weakSignalEvents + (finalRssi !== null && finalRssi <= -78 ? 1 : 0);
          reason = isBt ? classifyDisconnectReason(finalRssi ?? s.lastRssiDbm, weakEvents) : 'unknown';
          const newSum = finalRssi !== null ? s.rssiSum + finalRssi : s.rssiSum;
          const newCount = finalRssi !== null ? s.rssiSamples + 1 : s.rssiSamples;
          return {
            ...s,
            endMs: ts,
            durationMs,
            disconnectCount: 1,
            minRssiDbm:
              finalRssi !== null
                ? s.minRssiDbm !== null
                  ? Math.min(s.minRssiDbm, finalRssi)
                  : finalRssi
                : s.minRssiDbm,
            maxRssiDbm:
              finalRssi !== null
                ? s.maxRssiDbm !== null
                  ? Math.max(s.maxRssiDbm, finalRssi)
                  : finalRssi
                : s.maxRssiDbm,
            avgRssiDbm: newCount > 0 ? Math.round(newSum / newCount) : s.avgRssiDbm,
            lastRssiDbm: finalRssi ?? s.lastRssiDbm,
            rssiSum: newSum,
            rssiSamples: newCount,
            weakSignalEvents: weakEvents,
            proximityTrend: finalTrend,
            disconnectReasonProxy: reason,
          };
        }
        return s;
      })
      .filter((s) => s.endMs === null || s.endMs >= cutoffMs);

    if (!open && isBt) {
      reason = classifyDisconnectReason(finalRssi, finalRssi !== null && finalRssi <= -78 ? 1 : 0);
    }

    setSessions(nextSessions);
    if (activeBtKey === targetKey) {
      setActiveBtKey(null);
      setRecentRssiSamples([]);
    }
    if (activeKey === targetKey) setActiveKey(null);

    const agg = computeDeviceAgg(nextSessions, targetKey, ts);
    showOverlay({
      device,
      isConnected: false,
      isTestPreview: false,
      isUnknown,
      sessionDurationMs: durationMs,
      todayDurationMs: agg.todayDurationMs,
      currentVolumePct: volumePct,
      avgVolumePct: open ? open.avgVolumePct : agg.avgVolumePct,
      maxVolumePct: open ? open.maxVolumePct : agg.maxVolumePct,
      disconnectCount: agg.totalDisconnects,
      batteryPct: isBt ? device.lastBatteryPct : null,
      hasMic: !isBt ? wiredHasMic : false,
      lastRssiDbm: finalRssi,
      proximityTrend: finalTrend,
      disconnectReasonProxy: reason,
    });
  };

  const simulateOrphanRecovery = () => {
    let closed = 0;
    setSessions((prev) =>
      prev.map((s) => {
        if (s.endMs === null) {
          closed += 1;
          return {
            ...s,
            endMs: s.startMs,
            durationMs: 0,
            disconnectCount: 0,
            disconnectReasonProxy: 'interrupted_recovery',
          };
        }
        return s;
      }),
    );
    setActiveKey(null);
    setActiveBtKey(null);
    setRecentRssiSamples([]);
    setLifecycleNote(
      closed > 0
        ? `Recovered ${closed} orphaned open session(s) with 0 sec duration and "Ended on restart".`
        : 'No open sessions to recover — connect a device first to test startup recovery.',
    );
  };

  const simulate48hPurge = () => {
    const now = Date.now();
    const expiredEnd = now - RETENTION_WINDOW_MS - 60 * 60 * 1000;
    const expiredStart = expiredEnd - 20 * 60 * 1000;
    const cutoffMs = now - RETENTION_WINDOW_MS;
    const beforeCount = sessions.length;
    // Demonstrates inserting one completed row older than 48h and immediately purging it
    const withOld: PreviewSession[] = [
      ...sessions,
      {
        id: nextSessionIdRef.current++,
        deviceKey: KEY_ZEB_THUNDER,
        deviceName: 'Zebronics Zeb-Thunder',
        deviceMac: '',
        connectionType: 'BLUETOOTH',
        isKnown: true,
        startMs: expiredStart,
        endMs: expiredEnd,
        durationMs: 20 * 60 * 1000,
        disconnectCount: 1,
        avgVolumePct: 50,
        maxVolumePct: 60,
        batteryPct: null,
        hasMic: false,
        minRssiDbm: null,
        avgRssiDbm: null,
        maxRssiDbm: null,
        lastRssiDbm: null,
        rssiSum: 0,
        rssiSamples: 0,
        weakSignalEvents: 0,
        proximityTrend: TREND_UNAVAILABLE,
        disconnectReasonProxy: 'unknown',
      },
    ];
    const purged = withOld.filter((s) => s.endMs === null || s.endMs >= cutoffMs);
    const removed = withOld.length - purged.length;
    setSessions(purged);
    setLifecycleNote(
      `Purged ${removed} completed row(s) older than 48h. Active sessions and ${knownDevices.filter((d) => d.macAddress).length} saved MAC binding(s) stayed intact (${beforeCount} recent rows kept).`,
    );
  };

  const handleRunMatcher = () => {
    const result = matchBluetoothDevice(knownDevices, matcherName, matcherMac, autoBindEnabled);
    setKnownDevices(result.updatedDevices);
    setLastMatch(result);

    if (result.isUnknown) {
      simulateConnect(KEY_UNKNOWN, matcherName, matcherMac);
    } else {
      const agg = computeDeviceAgg(sessions, result.device.deviceKey, Date.now());
      showOverlay({
        device: result.device,
        isConnected: true,
        isTestPreview: true,
        isUnknown: false,
        sessionDurationMs: 0,
        todayDurationMs: agg.todayDurationMs,
        currentVolumePct: volumePct,
        avgVolumePct: agg.avgVolumePct,
        maxVolumePct: Math.max(agg.maxVolumePct, volumePct),
        disconnectCount: agg.totalDisconnects,
        batteryPct: result.device.lastBatteryPct,
        hasMic: false,
        lastRssiDbm: currentRssi,
        proximityTrend: currentRssi !== null ? 'Steady' : TREND_UNAVAILABLE,
        disconnectReasonProxy: 'unknown',
      });
    }
  };

  const handleResetPreview = () => {
    dismissOverlay();
    setKnownDevices(createInitialKnownDevices());
    setSessions([]);
    setActiveKey(null);
    setActiveBtKey(null);
    setRecentRssiSamples([]);
    setServiceRunning(false);
    setLastMatch(null);
    setLifecycleNote(null);
    setPhoneTab('overview');
  };

  const groupedTree = useMemo(() => {
    const items: TreeEntry[] = [
      ...PROJECT_FILES.map((f) => {
        const lastSlash = f.path.lastIndexOf('/');
        return {
          path: f.path,
          name: f.name,
          folder: lastSlash === -1 ? '(root)' : f.path.slice(0, lastSlash),
          meta: `${f.lines} lines · ${(new Blob([f.content]).size / 1024).toFixed(1)} KB`,
          selectablePath: f.path,
        };
      }),
      ...TRANSPARENT_PNG_ASSETS.map((a) => {
        const lastSlash = a.zipPath.lastIndexOf('/');
        return {
          path: a.zipPath,
          name: a.zipPath.slice(lastSlash + 1),
          folder: a.zipPath.slice(0, lastSlash),
          meta: '512×512 RGBA PNG',
          selectablePath: null,
        };
      }),
    ];

    const map = new Map<string, TreeEntry[]>();
    for (const item of items) {
      const list = map.get(item.folder) ?? [];
      list.push(item);
      map.set(item.folder, list);
    }
    return Array.from(map.entries()).sort((a, b) => a[0].localeCompare(b[0]));
  }, []);

  const allPermsReady = permOverlay && permBluetooth && permNotif;

  return (
    <section id="preview" className="space-y-5">
      <div className="flex flex-col md:flex-row md:items-end justify-between gap-4">
        <div>
          <h2 className="text-xl font-semibold tracking-tight text-[#0F172A]">
            Practical ZIP Preview
          </h2>
          <p className="mt-1 text-sm text-[#475569]">
            Interactive browser walkthrough of the v3 Android screens, overlay animations, signal bar, proximity trend, orphan-session recovery, 48-hour retention purge, and full archive tree. Starts empty with zero preloaded stats.
          </p>
        </div>

        <button
          type="button"
          onClick={handleResetPreview}
          className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium text-[#334155] bg-white border border-[#E2E8F0] rounded-lg hover:bg-[#F8FAFC] transition-colors whitespace-nowrap shrink-0 cursor-pointer self-start md:self-auto"
        >
          <RotateCcw className="w-3.5 h-3.5" aria-hidden="true" />
          Reset preview
        </button>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-8 items-start">
        {/* LEFT: Interactive Android phone frame */}
        <div className="lg:col-span-5 flex justify-center">
          <div className="relative w-full max-w-[348px] h-[680px] rounded-[34px] bg-[#0F172A] p-2.5 shadow-xl">
            <div className="relative w-full h-full rounded-[26px] bg-[#F4F6F8] overflow-hidden flex flex-col">
              <div className="h-7 px-5 bg-white flex items-center justify-between text-[11px] font-medium text-[#475569] shrink-0">
                <span className="tabular-nums">09:41</span>
                <span className="text-[10px] text-[#64748B]">Android · Offline</span>
              </div>

              <div className="bg-white border-b border-[#E2E8F0] px-4 pt-2 pb-2.5 shrink-0">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-[18px] font-semibold tracking-tight text-[#0F172A]">
                    Joybeat
                  </span>
                  <span
                    className={`text-[11px] font-medium ${
                      allPermsReady ? 'text-[#0F766E]' : 'text-[#B45309]'
                    }`}
                  >
                    {allPermsReady ? 'Ready' : 'Setup needed'}
                  </span>
                </div>

                <div className="mt-2.5 grid grid-cols-4 gap-1">
                  {(['overview', 'devices', 'logs', 'permissions'] as PhoneTab[]).map((tab) => {
                    const active = phoneTab === tab;
                    const label =
                      tab === 'overview'
                        ? 'Overview'
                        : tab === 'devices'
                          ? 'Devices'
                          : tab === 'logs'
                            ? 'Logs'
                            : 'Permissions';
                    return (
                      <button
                        key={tab}
                        type="button"
                        onClick={() => setPhoneTab(tab)}
                        className={`h-8 rounded-lg text-[11px] font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                          active
                            ? 'bg-[#E6F4F2] text-[#0F766E]'
                            : 'bg-transparent text-[#475569] hover:text-[#0F172A]'
                        }`}
                      >
                        {label}
                      </button>
                    );
                  })}
                </div>
              </div>

              <div className="flex-1 overflow-y-auto p-3.5 space-y-2.5">
                {phoneTab === 'overview' && (
                  <>
                    <div className="rounded-xl bg-white border border-[#E2E8F0] p-3.5">
                      <p className="text-[11px] text-[#64748B]">Most used device</p>
                      <p className="mt-0.5 text-[16px] font-semibold text-[#0F172A] leading-tight">
                        {overallMetrics.mostUsed ? overallMetrics.mostUsed.name : 'No usage recorded yet'}
                      </p>
                      <p className="mt-1 text-[11px] text-[#475569] tabular-nums">
                        {overallMetrics.mostUsed
                          ? `Total listening: ${formatDuration(overallMetrics.mostUsed.totalMs)}`
                          : 'Connect your headphones or earbuds to start tracking.'}
                      </p>
                      <p className="mt-1 text-[10px] text-[#64748B]">Showing last 48 hours</p>
                    </div>

                    <div className="rounded-xl bg-white border border-[#E2E8F0] p-3.5 grid grid-cols-3 divide-x divide-[#E2E8F0]">
                      <div className="pr-2">
                        <p className="text-[15px] font-semibold text-[#0F172A] tabular-nums">
                          {formatDuration(overallMetrics.todayDurationMs)}
                        </p>
                        <p className="mt-0.5 text-[10px] text-[#64748B]">Today total</p>
                      </div>
                      <div className="px-2">
                        <p className="text-[15px] font-semibold text-[#0F172A] tabular-nums">
                          {overallMetrics.totalDisconnects}
                        </p>
                        <p className="mt-0.5 text-[10px] text-[#64748B]">Disconnects</p>
                      </div>
                      <div className="pl-2">
                        <p className="text-[15px] font-semibold text-[#0F172A] tabular-nums">
                          {overallMetrics.avgVolumePct}%
                        </p>
                        <p className="mt-0.5 text-[10px] text-[#64748B]">Avg volume</p>
                      </div>
                    </div>

                    <div className="rounded-xl bg-white border border-[#E2E8F0] p-3.5">
                      <p className="text-[11px] text-[#64748B]">Signal &amp; drops</p>
                      <p className="mt-0.5 text-[13px] font-semibold text-[#0F172A] tabular-nums">
                        {formatSignalLabel(overallMetrics.lastRssiDbm)}
                      </p>
                      <div className="mt-2 w-full h-1.5 rounded bg-[#EEF2F5] overflow-hidden">
                        <div
                          className="h-full bg-[#0F766E] transition-all duration-200"
                          style={{ width: `${overallMetrics.lastSignalScorePct ?? 0}%` }}
                        />
                      </div>
                      <p className="mt-1.5 text-[11px] text-[#475569]">
                        {overallMetrics.lastRssiDbm !== null
                          ? `Trend: ${overallMetrics.lastProximityTrend}`
                          : TREND_UNAVAILABLE}
                      </p>
                      <p className="mt-0.5 text-[11px] text-[#64748B] tabular-nums">
                        Weak before drop: {overallMetrics.weakSignalDrops} · Sudden disconnect:{' '}
                        {overallMetrics.abruptDrops}
                      </p>
                    </div>

                    <div className="rounded-xl bg-white border border-[#E2E8F0] p-3.5">
                      <p className="text-[12px] font-semibold text-[#0F172A]">
                        {serviceRunning ? 'Monitor is running' : 'Monitor is stopped'}
                      </p>
                      <p className="mt-1 text-[11px] text-[#64748B] leading-snug">
                        The test button shows the real pop-up card over your screen without saving a fake session.
                      </p>
                      <div className="mt-3 grid grid-cols-2 gap-2">
                        <button
                          type="button"
                          onClick={() => setServiceRunning((prev) => !prev)}
                          className="h-9 rounded-lg bg-[#EEF2F5] text-[#0F172A] text-[11px] font-medium hover:bg-[#E2E8F0] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                        >
                          {serviceRunning ? 'Stop Monitor' : 'Start Monitor'}
                        </button>
                        <button
                          type="button"
                          onClick={() => triggerTestOverlay(KEY_ZEB_THUNDER)}
                          className="h-9 rounded-lg bg-[#0F172A] text-white text-[11px] font-medium hover:bg-[#1E293B] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                        >
                          [TEST] Overlay
                        </button>
                      </div>
                    </div>
                  </>
                )}

                {phoneTab === 'devices' && (
                  <div className="space-y-2.5">
                    {knownDevices.map((dev) => {
                      const agg = computeDeviceAgg(sessions, dev.deviceKey, nowMs);
                      const isConnected = activeKey === dev.deviceKey;
                      const detail =
                        dev.connectionType === 'BLUETOOTH'
                          ? `${
                              dev.lastBatteryPct !== null
                                ? `Battery: ${dev.lastBatteryPct}%`
                                : 'Battery not available'
                            }${dev.macAddress ? ' · Linked' : ''}`
                          : dev.lastHasMic
                            ? 'Wired · Mic ready'
                            : 'Wired headset';
                      return (
                        <div
                          key={dev.deviceKey}
                          className="rounded-xl bg-white border border-[#E2E8F0] p-3"
                        >
                          <div className="flex items-center gap-3">
                            {dev.isVector ? (
                              <MakpowerPremiumVector className="w-12 h-12 shrink-0" />
                            ) : (
                              dev.imageUrl && (
                                <img
                                  src={dev.imageUrl}
                                  alt={dev.displayName}
                                  referrerPolicy="no-referrer"
                                  className="w-12 h-12 object-contain shrink-0"
                                />
                              )
                            )}
                            <div className="min-w-0 flex-1">
                              <p className="text-[13px] font-semibold text-[#0F172A] truncate">
                                {dev.displayName}
                              </p>
                              <p className="text-[11px] text-[#475569]">
                                {isConnected ? 'Connected' : 'Standby'} · {detail}
                              </p>
                              {dev.macAddress && (
                                <p className="text-[10px] font-mono text-[#64748B] tabular-nums">
                                  MAC {dev.macAddress}
                                </p>
                              )}
                            </div>
                          </div>
                          <p className="mt-2 text-[10px] text-[#64748B] tabular-nums leading-snug">
                            Today {formatDuration(agg.todayDurationMs)} · Total {formatDuration(agg.totalDurationMs)} · {agg.totalDisconnects} drops
                            <br />
                            {dev.connectionType === 'BLUETOOTH'
                              ? formatSignalWithTrend(agg.lastRssiDbm, agg.lastProximityTrend)
                              : WIRED_NO_RF_LABEL}
                          </p>
                          <div className="mt-2.5 flex items-center gap-2">
                            <button
                              type="button"
                              onClick={() => triggerTestOverlay(dev.deviceKey)}
                              className="flex-1 h-8 rounded-lg bg-[#0F172A] text-white text-[11px] font-medium hover:bg-[#1E293B] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                            >
                              [TEST] Overlay
                            </button>
                            <button
                              type="button"
                              onClick={() =>
                                isConnected
                                  ? simulateDisconnect(dev.deviceKey)
                                  : simulateConnect(dev.deviceKey)
                              }
                              className="flex-1 h-8 rounded-lg bg-[#EEF2F5] text-[#0F172A] text-[11px] font-medium hover:bg-[#E2E8F0] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                            >
                              {isConnected ? 'Disconnect' : 'Connect'}
                            </button>
                          </div>
                        </div>
                      );
                    })}
                  </div>
                )}

                {phoneTab === 'logs' && (
                  <div className="rounded-xl bg-white border border-[#E2E8F0] p-3.5">
                    <p className="text-[13px] font-semibold text-[#0F172A]">
                      Connection history
                    </p>
                    <p className="mt-0.5 text-[10px] font-medium text-[#0F766E]">
                      Showing last 48 hours
                    </p>
                    <p className="mt-0.5 text-[10px] text-[#64748B] tabular-nums">
                      High-volume sessions (&gt;={HIGH_VOLUME_THRESHOLD_PCT}%): {overallMetrics.highVolSessions} · Unknown alerts: {overallMetrics.unknownSessionCount}
                    </p>

                    {sessions.length === 0 ? (
                      <p className="mt-3 text-[11px] text-[#64748B] leading-relaxed">
                        No listening sessions yet. Connect your headphones or plug in a headset to begin.
                      </p>
                    ) : (
                      <div className="mt-2.5 divide-y divide-[#E2E8F0]">
                        {sessions.slice(0, 12).map((log) => {
                          const dur =
                            log.endMs === null ? Math.max(0, nowMs - log.startMs) : log.durationMs;
                          const isUnknown = !log.isKnown || log.deviceKey === KEY_UNKNOWN;
                          return (
                            <div key={log.id} className="py-2.5 first:pt-1 last:pb-0">
                              <div className="flex items-start justify-between gap-2">
                                <p
                                  className={`text-[12px] font-semibold leading-tight ${
                                    isUnknown ? 'text-[#9A3412]' : 'text-[#0F172A]'
                                  }`}
                                >
                                  {isUnknown ? `Unknown Device · ${log.deviceName}` : log.deviceName}
                                </p>
                                <span className="text-[11px] font-medium text-[#0F766E] tabular-nums shrink-0">
                                  {formatDuration(dur)}
                                </span>
                              </div>
                              <p className="mt-0.5 text-[10px] text-[#64748B] tabular-nums leading-snug">
                                {formatTimestamp(log.startMs)} →{' '}
                                {log.endMs ? formatTimestamp(log.endMs) : 'Active'}
                                <br />
                                Avg {log.avgVolumePct}% / Max {log.maxVolumePct}%
                                {log.maxVolumePct >= HIGH_VOLUME_THRESHOLD_PCT ? ' · High volume' : ''}
                                {log.connectionType === 'BLUETOOTH' &&
                                  (log.batteryPct !== null
                                    ? ` · Battery: ${log.batteryPct}%`
                                    : ' · Battery not available')}
                                <br />
                                {log.connectionType === 'BLUETOOTH' ? (
                                  <>
                                    {log.minRssiDbm !== null
                                      ? `Peak ${log.maxRssiDbm} / Avg ${log.avgRssiDbm} / Low ${log.minRssiDbm} dBm · ${log.proximityTrend}`
                                      : TREND_UNAVAILABLE}
                                    {log.endMs !== null &&
                                      ` · ${formatDropReasonLabel(log.disconnectReasonProxy)}`}
                                  </>
                                ) : (
                                  WIRED_NO_RF_LABEL
                                )}
                              </p>
                            </div>
                          );
                        })}
                      </div>
                    )}
                  </div>
                )}

                {phoneTab === 'permissions' && (
                  <div className="space-y-2.5">
                    {[
                      {
                        title: 'Screen Overlay',
                        desc: 'Lets the white Joybeat pop-up card appear over any screen.',
                        ok: permOverlay,
                        toggle: () => setPermOverlay((v) => !v),
                      },
                      {
                        title: 'Bluetooth Access',
                        desc: 'Allows Joybeat to detect your Bluetooth headphones and earbuds.',
                        ok: permBluetooth,
                        toggle: () => setPermBluetooth((v) => !v),
                      },
                      {
                        title: 'Alerts',
                        desc: 'Shows a quiet status notification while Joybeat is watching your devices.',
                        ok: permNotif,
                        toggle: () => setPermNotif((v) => !v),
                      },
                    ].map((item) => (
                      <div
                        key={item.title}
                        className="rounded-xl bg-white border border-[#E2E8F0] p-3.5"
                      >
                        <p className="text-[13px] font-semibold text-[#0F172A]">{item.title}</p>
                        <p className="mt-0.5 text-[11px] text-[#64748B] leading-snug">{item.desc}</p>
                        <p
                          className={`mt-1.5 text-[11px] font-medium ${
                            item.ok ? 'text-[#0F766E]' : 'text-[#B91C1C]'
                          }`}
                        >
                          {item.ok ? 'Allowed' : 'Not allowed yet'}
                        </p>
                        <button
                          type="button"
                          onClick={item.toggle}
                          className="mt-2 w-full h-8 rounded-lg bg-[#EEF2F5] text-[#0F172A] text-[11px] font-medium hover:bg-[#E2E8F0] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                        >
                          {item.ok ? 'Simulate revoked' : `Allow ${item.title}`}
                        </button>
                      </div>
                    ))}
                  </div>
                )}
              </div>

              {/* System-Wide Half-Screen Overlay Simulation */}
              {overlay && (
                <button
                  key={overlay.id}
                  type="button"
                  onClick={dismissOverlay}
                  aria-label="Dismiss overlay preview"
                  className="anim-backdrop-in absolute inset-0 bg-[#0F172A]/50 flex flex-col justify-end text-center cursor-pointer"
                >
                  <div className="anim-sheet-in w-full bg-white rounded-t-[26px] px-5 pt-3 pb-5 shadow-2xl flex flex-col items-center">
                    <div className="w-9 h-1 rounded-full bg-[#E2E8F0] mb-3.5" />

                    <span
                      className={`text-[11px] font-semibold px-3 py-1 rounded-lg ${
                        overlay.isUnknown
                          ? 'bg-[#FFEDD5] text-[#9A3412]'
                          : overlay.isConnected
                            ? 'bg-[#E6F4F2] text-[#0F766E]'
                            : 'bg-[#EEF2F5] text-[#475569]'
                      }`}
                    >
                      {overlay.isUnknown
                        ? 'Unknown Device'
                        : overlay.isConnected
                          ? overlay.isTestPreview
                            ? '[TEST] Connected'
                            : 'Connected'
                          : 'Disconnected'}
                    </span>

                    <p className="mt-2.5 text-[18px] font-semibold text-[#0F172A] max-w-full truncate">
                      {overlay.device.displayName}
                    </p>
                    <p className="mt-0.5 text-[11px] text-[#64748B]">
                      {overlay.isUnknown
                        ? overlay.isConnected
                          ? 'Unrecognized Bluetooth device'
                          : 'Unrecognized device · Disconnected'
                        : overlay.device.connectionType === 'WIRED'
                          ? overlay.hasMic
                            ? 'Wired headset · Mic ready'
                            : 'Wired headset'
                          : 'Bluetooth'}
                    </p>

                    <div className="my-3 h-[144px] flex items-center justify-center">
                      {overlay.isUnknown ? (
                        <UnknownAnimatedVector />
                      ) : overlay.device.isVector ? (
                        <MakpowerPremiumVector className="anim-hero-enter anim-hero-float w-36 h-36" />
                      ) : (
                        overlay.device.imageUrl && (
                          <img
                            src={overlay.device.imageUrl}
                            alt={overlay.device.displayName}
                            referrerPolicy="no-referrer"
                            className="anim-hero-enter anim-hero-float w-36 h-36 object-contain select-none pointer-events-none"
                          />
                        )
                      )}
                    </div>

                    <div className="w-full h-px bg-[#E2E8F0] mb-3" />

                    {overlay.isUnknown ? (
                      <div className="space-y-1.5 text-[12px] w-full">
                        <p className="font-semibold text-[#9A3412]">
                          Srikn, this is not your device
                        </p>
                        <p className="text-[#0F172A] tabular-nums">
                          {overlay.isConnected
                            ? formatSignalWithTrend(overlay.lastRssiDbm, overlay.proximityTrend)
                            : formatDropReasonLabel(overlay.disconnectReasonProxy)}
                        </p>
                        <p className="text-[#475569]">
                          {overlay.isConnected
                            ? 'Not saved to your 3 known devices'
                            : `Session ${formatDuration(overlay.sessionDurationMs)} · Not saved to known devices`}
                        </p>
                      </div>
                    ) : overlay.isConnected ? (
                      <div className="space-y-1.5 text-[12px] w-full tabular-nums">
                        <p className="text-[#0F172A]">
                          Active {formatDuration(overlay.sessionDurationMs)} · Today{' '}
                          {formatDuration(overlay.todayDurationMs)}
                        </p>
                        <p
                          className={
                            overlay.currentVolumePct >= HIGH_VOLUME_THRESHOLD_PCT
                              ? 'font-medium text-[#B45309]'
                              : 'text-[#0F172A]'
                          }
                        >
                          Volume {overlay.currentVolumePct}%
                          {overlay.avgVolumePct > 0 ? ` (avg ${overlay.avgVolumePct}%)` : ''}
                          {overlay.currentVolumePct >= HIGH_VOLUME_THRESHOLD_PCT
                            ? ' · High volume'
                            : ''}
                        </p>
                        <p className="text-[#475569]">
                          {overlay.device.connectionType === 'WIRED'
                            ? WIRED_NO_RF_LABEL
                            : `${
                                overlay.batteryPct !== null
                                  ? `Battery: ${overlay.batteryPct}%`
                                  : 'Battery not available'
                              } · ${formatSignalWithTrend(overlay.lastRssiDbm, overlay.proximityTrend)}`}
                        </p>
                      </div>
                    ) : (
                      <div className="space-y-1.5 text-[12px] w-full tabular-nums">
                        <p className="text-[#0F172A]">
                          Session {formatDuration(overlay.sessionDurationMs)} · Today{' '}
                          {formatDuration(overlay.todayDurationMs)}
                        </p>
                        <p
                          className={
                            overlay.maxVolumePct >= HIGH_VOLUME_THRESHOLD_PCT
                              ? 'font-medium text-[#B45309]'
                              : 'text-[#0F172A]'
                          }
                        >
                          Avg {overlay.avgVolumePct}% · Max {overlay.maxVolumePct}%
                          {overlay.maxVolumePct >= HIGH_VOLUME_THRESHOLD_PCT
                            ? ' · High volume'
                            : ''}
                        </p>
                        <p className="text-[#475569]">
                          {overlay.device.connectionType === 'BLUETOOTH'
                            ? `Disconnects: ${overlay.disconnectCount} · ${formatDropReasonLabel(overlay.disconnectReasonProxy)}`
                            : `Disconnects: ${overlay.disconnectCount} · ${WIRED_NO_RF_LABEL}`}
                        </p>
                      </div>
                    )}

                    {overlay.device.connectionType === 'BLUETOOTH' &&
                      overlay.lastRssiDbm !== null && (
                        <div className="mt-2.5 w-40 h-1.5 rounded bg-[#EEF2F5] overflow-hidden">
                          <div
                            className="h-full bg-[#0F766E]"
                            style={{ width: `${scoreFromRssi(overlay.lastRssiDbm)}%` }}
                          />
                        </div>
                      )}

                    <div className="mt-3.5 w-24 h-1 rounded-full bg-[#EEF2F5] overflow-hidden">
                      <div
                        className="anim-dismiss-bar h-full w-full bg-[#0F766E]"
                        style={{ animationDuration: `${AUTO_DISMISS_MS}ms` }}
                      />
                    </div>
                    <p className="mt-1.5 text-[10px] text-[#64748B]">Tap anywhere to close</p>
                  </div>
                </button>
              )}
            </div>
          </div>
        </div>

        {/* RIGHT: Practical inspector panels */}
        <div className="lg:col-span-7 space-y-4">
          <div className="flex items-center gap-1 p-1 bg-[#EBEEF2] rounded-lg overflow-x-auto">
            {(
              [
                { id: 'events', label: 'Events & Signal' },
                { id: 'matcher', label: 'Device Matcher' },
                { id: 'tree', label: `ZIP Contents (${PROJECT_FILES.length + TRANSPARENT_PNG_ASSETS.length})` },
              ] as { id: InspectorTab; label: string }[]
            ).map((tab) => {
              const active = inspectorTab === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  onClick={() => setInspectorTab(tab.id)}
                  className={`px-3.5 py-2 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                    active
                      ? 'bg-white text-[#0F172A] shadow-sm'
                      : 'text-[#475569] hover:text-[#0F172A]'
                  }`}
                >
                  {tab.label}
                </button>
              );
            })}
          </div>

          {inspectorTab === 'events' && (
            <div className="rounded-xl bg-white border border-[#E2E8F0] divide-y divide-[#E2E8F0]">
              <div className="p-5 space-y-3">
                <h3 className="text-sm font-semibold text-[#0F172A]">
                  Trigger automatic session lifecycle &amp; recovery checks
                </h3>
                <p className="text-xs text-[#64748B]">
                  In-memory preview only — tests exact Kotlin behavior without inserting fake data into the Android APK.
                </p>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5 pt-1">
                  <button
                    type="button"
                    onClick={() => simulateConnect(KEY_ZEB_THUNDER)}
                    className="h-10 px-4 rounded-lg bg-[#0F766E] text-white text-xs font-medium hover:bg-[#0D655E] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    Connect Zeb-Thunder
                  </button>
                  <button
                    type="button"
                    onClick={() => simulateDisconnect(KEY_ZEB_THUNDER)}
                    className="h-10 px-4 rounded-lg bg-[#EEF2F5] text-[#0F172A] text-xs font-medium hover:bg-[#E2E8F0] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    Disconnect Zeb-Thunder
                  </button>
                  <button
                    type="button"
                    onClick={() => simulateConnect(KEY_NORD_BUDS)}
                    className="h-10 px-4 rounded-lg bg-[#0F766E] text-white text-xs font-medium hover:bg-[#0D655E] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    Connect Nord Buds 3r
                  </button>
                  <button
                    type="button"
                    onClick={() => simulateDisconnect(KEY_NORD_BUDS)}
                    className="h-10 px-4 rounded-lg bg-[#EEF2F5] text-[#0F172A] text-xs font-medium hover:bg-[#E2E8F0] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    Disconnect Nord Buds 3r
                  </button>
                  <button
                    type="button"
                    onClick={() => simulateConnect(KEY_MAKPOWER)}
                    className="h-10 px-4 rounded-lg bg-[#0F172A] text-white text-xs font-medium hover:bg-[#1E293B] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    Plug in Makpower (Vector)
                  </button>
                  <button
                    type="button"
                    onClick={() => simulateDisconnect(KEY_MAKPOWER)}
                    className="h-10 px-4 rounded-lg bg-[#EEF2F5] text-[#0F172A] text-xs font-medium hover:bg-[#E2E8F0] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    Unplug Makpower (Vector)
                  </button>
                  <button
                    type="button"
                    onClick={() => simulateConnect(KEY_UNKNOWN)}
                    className="sm:col-span-2 h-10 px-4 rounded-lg bg-[#FFEDD5] text-[#9A3412] text-xs font-semibold hover:bg-[#FED7AA] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    Trigger Unknown Device Alert (&ldquo;Srikn, this is not your device&rdquo;)
                  </button>
                  <button
                    type="button"
                    onClick={simulateOrphanRecovery}
                    className="h-9 px-3 rounded-lg border border-[#E2E8F0] text-[#334155] text-xs font-medium hover:bg-[#F8FAFC] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    Test orphan recovery
                  </button>
                  <button
                    type="button"
                    onClick={simulate48hPurge}
                    className="h-9 px-3 rounded-lg border border-[#E2E8F0] text-[#334155] text-xs font-medium hover:bg-[#F8FAFC] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    Test 48h retention purge
                  </button>
                </div>

                {lifecycleNote && (
                  <p className="text-xs text-[#0F766E] pt-1" role="status">
                    {lifecycleNote}
                  </p>
                )}
              </div>

              {/* SignalAnalyzer live math & proximity trend ring buffer */}
              <div className="p-5 space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h3 className="text-sm font-semibold text-[#0F172A]">
                    SignalAnalyzer &amp; proximity trend
                  </h3>
                  <span className="text-xs font-mono text-[#0F766E] tabular-nums">
                    {rssiAvailable
                      ? `${rssiValue} dBm · ${bucketFromRssi(rssiValue)} (${scoreFromRssi(rssiValue)}%)`
                      : TREND_UNAVAILABLE}
                  </span>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                  <div className="space-y-2">
                    <div className="flex items-center justify-between text-xs">
                      <label htmlFor="rssi-slider" className="text-[#334155] font-medium">
                        Bluetooth RSSI
                      </label>
                      <button
                        type="button"
                        onClick={() => setRssiAvailable((v) => !v)}
                        className="text-[11px] font-medium text-[#0F766E] hover:underline cursor-pointer"
                      >
                        {rssiAvailable ? 'Set unavailable' : 'Enable RSSI'}
                      </button>
                    </div>
                    <input
                      id="rssi-slider"
                      type="range"
                      min={-100}
                      max={-40}
                      step={1}
                      disabled={!rssiAvailable}
                      value={rssiValue}
                      onChange={(e) => setRssiValue(Number(e.target.value))}
                      className="w-full accent-[#0F766E] disabled:opacity-40"
                    />
                    <div className="flex items-center justify-between gap-2">
                      <p className="text-[11px] text-[#64748B] tabular-nums">
                        Drop:{' '}
                        <span className="text-[#0F172A] font-medium">
                          {formatDropReasonLabel(
                            classifyDisconnectReason(
                              currentRssi,
                              currentRssi !== null && currentRssi <= -78 ? 1 : 0,
                            ),
                          )}
                        </span>
                      </p>
                      <button
                        type="button"
                        onClick={simulateRssiSample}
                        className="px-2.5 py-1 rounded bg-[#E6F4F2] text-[#0F766E] text-[11px] font-medium hover:bg-[#CCFBF1] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                      >
                        Send RSSI sample
                      </button>
                    </div>
                    {recentRssiSamples.length > 0 && (
                      <p className="text-[10px] font-mono text-[#64748B] tabular-nums">
                        Window ({recentRssiSamples.length}/4): [{recentRssiSamples.join(', ')}] dBm →{' '}
                        {computeProximityTrend(recentRssiSamples)}
                      </p>
                    )}
                  </div>

                  <div className="space-y-2">
                    <div className="flex items-center justify-between text-xs">
                      <label htmlFor="bat-slider" className="text-[#334155] font-medium">
                        Single overall battery %
                      </label>
                      <button
                        type="button"
                        onClick={() => setBatteryAvailable((v) => !v)}
                        className="text-[11px] font-medium text-[#0F766E] hover:underline cursor-pointer"
                      >
                        {batteryAvailable ? 'Not exposed' : 'Expose %'}
                      </button>
                    </div>
                    <input
                      id="bat-slider"
                      type="range"
                      min={5}
                      max={100}
                      step={1}
                      disabled={!batteryAvailable}
                      value={batteryValue}
                      onChange={(e) => setBatteryValue(Number(e.target.value))}
                      className="w-full accent-[#0F766E] disabled:opacity-40"
                    />
                    <p className="text-[11px] text-[#64748B] tabular-nums">
                      {batteryAvailable
                        ? `Shows "Battery: ${batteryValue}%" (no L/R/case split)`
                        : 'Shows "Battery not available"'}
                    </p>
                  </div>

                  <div className="space-y-2">
                    <div className="flex items-center justify-between text-xs">
                      <label htmlFor="vol-slider" className="text-[#334155] font-medium">
                        Media volume %
                      </label>
                      <span
                        className={`text-[11px] font-mono tabular-nums ${
                          volumePct >= HIGH_VOLUME_THRESHOLD_PCT
                            ? 'text-[#B45309] font-medium'
                            : 'text-[#475569]'
                        }`}
                      >
                        {volumePct}%{volumePct >= HIGH_VOLUME_THRESHOLD_PCT ? ' · High' : ''}
                      </span>
                    </div>
                    <input
                      id="vol-slider"
                      type="range"
                      min={0}
                      max={100}
                      step={5}
                      value={volumePct}
                      onChange={(e) => setVolumePct(Number(e.target.value))}
                      className="w-full accent-[#0F172A]"
                    />
                  </div>

                  <div className="flex items-end">
                    <label className="flex items-center gap-2 text-xs text-[#334155] cursor-pointer select-none pb-1.5">
                      <input
                        type="checkbox"
                        checked={wiredHasMic}
                        onChange={(e) => setWiredHasMic(e.target.checked)}
                        className="accent-[#0F766E] rounded"
                      />
                      Wired headset has microphone
                    </label>
                  </div>
                </div>
              </div>
            </div>
          )}

          {inspectorTab === 'matcher' && (
            <div className="rounded-xl bg-white border border-[#E2E8F0] p-5 space-y-4">
              <div>
                <h3 className="text-sm font-semibold text-[#0F172A]">
                  Name-first + MAC auto-bind tester
                </h3>
                <p className="mt-1 text-xs text-[#64748B]">
                  Mirrors <span className="font-mono text-[#0F172A]">AudioLogDb.matchBluetoothDevice()</span>: matches case-insensitive name/alias first, auto-binds MAC in the persistent <span className="font-mono text-[#0F172A]">devices</span> table (outside the 48h purge), falls back to saved MAC after renaming, and routes anything else to the Unknown Device alert.
                </p>
              </div>

              <div className="flex flex-wrap gap-2">
                {[
                  { label: 'Zeb-Thunder', name: 'Zeb-Thunder', mac: '41:42:9A:00:11:22' },
                  { label: 'Renamed Zeb (MAC fallback)', name: 'My Studio Cans', mac: '41:42:9A:00:11:22' },
                  { label: 'Buds 3 Pro', name: 'Buds 3 Pro', mac: 'BC:F2:92:45:7E:10' },
                  { label: 'Stranger BT', name: 'JBL Tune 510BT', mac: 'A4:77:33:90:1B:4E' },
                ].map((preset) => (
                  <button
                    key={preset.label}
                    type="button"
                    onClick={() => {
                      setMatcherName(preset.name);
                      setMatcherMac(preset.mac);
                    }}
                    className="px-3 py-1.5 rounded-md bg-[#F4F6F8] hover:bg-[#E2E8F0] text-xs font-medium text-[#334155] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    {preset.label}
                  </button>
                ))}
              </div>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <div>
                  <label htmlFor="matcher-name" className="block text-xs font-medium text-[#334155] mb-1">
                    Incoming Bluetooth name
                  </label>
                  <input
                    id="matcher-name"
                    type="text"
                    value={matcherName}
                    onChange={(e) => setMatcherName(e.target.value)}
                    placeholder="e.g. Zeb-Thunder"
                    className="w-full h-10 px-3 text-sm bg-white border border-[#E2E8F0] rounded-lg text-[#0F172A] focus:outline-none focus:ring-2 focus:ring-[#0F766E]/25 focus:border-[#0F766E]"
                  />
                </div>
                <div>
                  <label htmlFor="matcher-mac" className="block text-xs font-medium text-[#334155] mb-1">
                    Bluetooth MAC address
                  </label>
                  <input
                    id="matcher-mac"
                    type="text"
                    value={matcherMac}
                    onChange={(e) => setMatcherMac(e.target.value)}
                    placeholder="AA:BB:CC:DD:EE:FF"
                    className="w-full h-10 px-3 text-sm font-mono tabular-nums bg-white border border-[#E2E8F0] rounded-lg text-[#0F172A] focus:outline-none focus:ring-2 focus:ring-[#0F766E]/25 focus:border-[#0F766E]"
                  />
                </div>
              </div>

              <div className="flex flex-wrap items-center justify-between gap-3">
                <label className="flex items-center gap-2 text-xs text-[#334155] cursor-pointer select-none">
                  <input
                    type="checkbox"
                    checked={autoBindEnabled}
                    onChange={(e) => setAutoBindEnabled(e.target.checked)}
                    className="accent-[#0F766E]"
                  />
                  Auto-bind MAC on first name match
                </label>

                <button
                  type="button"
                  onClick={handleRunMatcher}
                  className="h-10 px-5 rounded-lg bg-[#0F766E] text-white text-xs font-medium hover:bg-[#0D655E] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                >
                  Run match &amp; show overlay
                </button>
              </div>

              {lastMatch && (
                <div className="pt-3 border-t border-[#E2E8F0] text-xs space-y-1">
                  <p className="font-semibold text-[#0F172A]">
                    Result:{' '}
                    <span className={lastMatch.isUnknown ? 'text-[#9A3412]' : 'text-[#0F766E]'}>
                      {lastMatch.isUnknown
                        ? `Unknown Device — "Srikn, this is not your device"`
                        : `${lastMatch.device.displayName} (matched by ${lastMatch.matchedBy})`}
                    </span>
                  </p>
                  <p className="text-[#64748B]">
                    {lastMatch.autoBoundMac
                      ? `Auto-bound MAC ${lastMatch.device.macAddress} to ${lastMatch.device.displayName}.`
                      : lastMatch.isUnknown
                        ? 'Logged under is_known = 0 (device_key = "unknown") so your 3 known devices stay clean.'
                        : lastMatch.device.macAddress
                          ? `Stored MAC: ${lastMatch.device.macAddress}`
                          : 'No MAC stored yet.'}
                  </p>
                </div>
              )}

              <div className="pt-3 border-t border-[#E2E8F0]">
                <p className="text-xs font-medium text-[#334155] mb-2">
                  Persistent MAC bindings (never purged at 48h)
                </p>
                <div className="divide-y divide-[#F1F5F9] text-xs">
                  {knownDevices
                    .filter((d) => d.connectionType === 'BLUETOOTH')
                    .map((d) => (
                      <div key={d.deviceKey} className="py-1.5 flex items-center justify-between gap-2">
                        <span className="text-[#0F172A]">{d.displayName}</span>
                        <span className="font-mono text-[#64748B] tabular-nums">
                          {d.macAddress || 'Not bound yet'}
                        </span>
                      </div>
                    ))}
                </div>
              </div>
            </div>
          )}

          {inspectorTab === 'tree' && (
            <div className="rounded-xl bg-white border border-[#E2E8F0] overflow-hidden">
              <div className="px-5 py-3.5 border-b border-[#E2E8F0] flex items-center justify-between gap-3">
                <p className="text-xs font-mono font-medium text-[#0F172A]">
                  Joybeat-Android/
                </p>
                <p className="text-xs text-[#64748B] tabular-nums">
                  {PROJECT_FILES.length} source files · {TRANSPARENT_PNG_ASSETS.length} cutouts
                </p>
              </div>
              <div className="max-h-[540px] overflow-y-auto divide-y divide-[#F1F5F9]">
                {groupedTree.map(([folder, files]) => {
                  const isOpen = expandedFolders[folder] ?? false;
                  return (
                    <div key={folder}>
                      <button
                        type="button"
                        onClick={() =>
                          setExpandedFolders((prev) => ({ ...prev, [folder]: !isOpen }))
                        }
                        className="w-full px-4 py-2.5 flex items-center justify-between gap-2 text-left hover:bg-[#F8FAFC] transition-colors cursor-pointer"
                      >
                        <span className="flex items-center gap-2 min-w-0">
                          <ChevronRight
                            className={`w-3.5 h-3.5 text-[#64748B] shrink-0 transition-transform ${
                              isOpen ? 'rotate-90' : ''
                            }`}
                            aria-hidden="true"
                          />
                          <Folder className="w-3.5 h-3.5 text-[#0F766E] shrink-0" aria-hidden="true" />
                          <span className="text-xs font-mono text-[#0F172A] truncate">
                            {folder}
                          </span>
                        </span>
                        <span className="text-[11px] font-mono text-[#64748B] tabular-nums shrink-0">
                          {files.length}
                        </span>
                      </button>

                      {isOpen && (
                        <div className="bg-[#F8FAFC]/70 divide-y divide-[#EEF2F5]">
                          {files.map((item) => (
                            <div
                              key={item.path}
                              className="pl-11 pr-4 py-2 flex items-center justify-between gap-3"
                            >
                              {item.selectablePath ? (
                                <button
                                  type="button"
                                  onClick={() => onSelectSourceFile(item.selectablePath!)}
                                  className="flex items-center gap-2 min-w-0 text-left group cursor-pointer"
                                >
                                  <FileCode2
                                    className="w-3.5 h-3.5 text-[#64748B] group-hover:text-[#0F766E] shrink-0"
                                    aria-hidden="true"
                                  />
                                  <span className="text-xs font-mono text-[#334155] group-hover:text-[#0F766E] group-hover:underline truncate">
                                    {item.name}
                                  </span>
                                </button>
                              ) : (
                                <a href="#cutouts" className="flex items-center gap-2 min-w-0 text-left group">
                                  <FileImage
                                    className="w-3.5 h-3.5 text-[#0F766E] shrink-0"
                                    aria-hidden="true"
                                  />
                                  <span className="text-xs font-mono text-[#334155] group-hover:text-[#0F766E] group-hover:underline truncate">
                                    {item.name}
                                  </span>
                                </a>
                              )}
                              <span className="text-[11px] font-mono text-[#64748B] tabular-nums whitespace-nowrap shrink-0">
                                {item.meta}
                              </span>
                            </div>
                          ))}
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            </div>
          )}
        </div>
      </div>
    </section>
  );
}
