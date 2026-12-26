import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { FormEvent } from "react";
import { decode, isFull, isShort, recoverNearest } from "@erikmichelson/open-location-code-ts";
import type { Session } from "@supabase/supabase-js";
import { isSupabaseConfigured, supabase } from "./lib/supabase";

type Family = { id: string; name: string; created_at: string };
type Device = {
  id: string;
  device_name: string;
  is_online: boolean;
  sharing_enabled: boolean;
  location_permission: string;
  location_services_enabled: boolean | null;
  connectivity_state: string;
  battery_percent: number | null;
  battery_charging: boolean | null;
  last_seen_at: string | null;
  last_location_at: string | null;
};
type UsageEvent = {
  id: number;
  device_id: string;
  app_label: string | null;
  package_name: string;
  event_type: "foreground" | "background";
  event_at: string;
};
type LocationPoint = {
  id: number;
  device_id: string;
  recorded_at: string;
  latitude: number;
  longitude: number;
  accuracy_m: number | null;
};
type SafetyAlert = {
  id: string;
  device_id: string | null;
  alert_type: string;
  message: string | null;
  created_at: string;
  read_at: string | null;
};
type ScreenEvent = {
  id: number;
  device_id: string;
  event_type: "screen_on" | "screen_off";
  event_at: string;
};
type ScreenSession = {
  deviceId: string;
  startedAt: string;
  endedAt: string | null;
  durationMs: number;
};
type BatteryPoint = {
  id: number;
  device_id: string;
  battery_percent: number;
  charging: boolean | null;
  recorded_at: string;
};
type SafeZone = {
  id: string;
  device_id: string;
  name: string;
  center_latitude: number;
  center_longitude: number;
  radius_m: number;
  enabled: boolean;
};

function readableError(error: unknown) {
  if (error instanceof Error && error.message) return error.message;
  if (error && typeof error === "object") {
    const detail = error as { message?: unknown; details?: unknown; hint?: unknown; code?: unknown };
    const message = typeof detail.message === "string" ? detail.message : "";
    const details = typeof detail.details === "string" ? detail.details : "";
    const hint = typeof detail.hint === "string" ? detail.hint : "";
    const code = typeof detail.code === "string" ? detail.code : "";
    const parts = [message, details, hint, code ? `Code: ${code}` : ""].filter(Boolean);
    if (parts.length) return parts.join(" · ");
  }
  return "Something went wrong. Please try again. Check your connection and try refreshing.";
}

function formatDate(value: string | null) {
  if (!value) return "Not reported yet";
  return new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" }).format(new Date(value));
}

function isLocationFresh(value: string | null) {
  return value != null && Date.now() - new Date(value).getTime() < 3 * 60 * 1000;
}

function formatDuration(milliseconds: number) {
  const totalMinutes = Math.max(0, Math.floor(milliseconds / 60000));
  const hours = Math.floor(totalMinutes / 60);
  const minutes = totalMinutes % 60;
  return hours > 0 ? `${hours}h ${minutes}m` : `${minutes}m`;
}

function durationSince(value: string) {
  const minutes = Math.max(0, Math.floor((Date.now() - new Date(value).getTime()) / 60000));
  if (minutes < 1) return "Just now";
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.floor(minutes / 60);
  return `${hours}h ${minutes % 60}m ago`;
}

function PageControls({ page, setPage, total }: { page: number; setPage: (page: number) => void; total: number }) {
  const pages = Math.max(1, Math.ceil(total / 5));
  if (total <= 5) return null;
  return <div className="pagination"><button className="secondary-button compact" disabled={page === 0} onClick={() => setPage(Math.max(0, page - 1))}>Previous</button><span>Page {page + 1} of {pages}</span><button className="secondary-button compact" disabled={page >= pages - 1} onClick={() => setPage(Math.min(pages - 1, page + 1))}>Next</button></div>;
}


declare global {
  interface Window { L?: any }
}

function LocationMap({ latitude, longitude, accuracy }: { latitude: number; longitude: number; accuracy: number | null }) {
  const mapElement = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<any>(null);
  const layerRef = useRef<any>(null);
  const markerRef = useRef<any>(null);
  const accuracyRef = useRef<any>(null);
  const [mapMode, setMapMode] = useState<"street" | "satellite">("satellite");
  const mapModeRef = useRef<"street" | "satellite">("street");
  useEffect(() => {
    let disposed = false;
    const setup = () => {
      if (disposed || !mapElement.current || !window.L || mapRef.current) return;
      const L = window.L;
      const map = L.map(mapElement.current).setView([latitude, longitude], 16);
      const street = L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", { maxZoom: 19, attribution: '&copy; OpenStreetMap contributors' });
      const satellite = L.tileLayer("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}", { maxZoom: 19, attribution: 'Imagery &copy; Esri, Maxar, Earthstar Geographics' });
      const initialLayer = mapModeRef.current === "satellite" ? satellite : street;
      initialLayer.addTo(map);
      const marker = L.marker([latitude, longitude]).addTo(map);
      const accuracyCircle = accuracy != null ? L.circle([latitude, longitude], { radius: accuracy, color: "#38a5ff", fillColor: "#38a5ff", fillOpacity: 0.12, weight: 2 }).addTo(map) : null;
      mapRef.current = map; layerRef.current = { street, satellite }; markerRef.current = marker; accuracyRef.current = accuracyCircle;
      window.setTimeout(() => map.invalidateSize(), 100);
    };
    if (window.L) setup();
    else {
      const existing = document.querySelector<HTMLScriptElement>('script[data-familytrack-leaflet]');
      const script = existing ?? document.createElement("script");
      if (!existing) { script.src = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"; script.async = true; script.dataset.familytrackLeaflet = "true"; document.head.appendChild(script); }
      script.addEventListener("load", setup);
    }
    return () => { disposed = true; if (mapRef.current) mapRef.current.remove(); mapRef.current = null; layerRef.current = null; markerRef.current = null; accuracyRef.current = null; };
  }, []);
  useEffect(() => {
    mapModeRef.current = mapMode;
    if (!mapRef.current || !layerRef.current) return;
    const { street, satellite } = layerRef.current;
    if (mapMode === "satellite") { mapRef.current.removeLayer(street); satellite.addTo(mapRef.current); }
    else { mapRef.current.removeLayer(satellite); street.addTo(mapRef.current); }
  }, [mapMode]);
  useEffect(() => {
    if (!mapRef.current || !markerRef.current) return;
    markerRef.current.setLatLng([latitude, longitude]);
    mapRef.current.setView([latitude, longitude], mapRef.current.getZoom(), { animate: false });
    if (accuracy != null) {
      if (accuracyRef.current) accuracyRef.current.setLatLng([latitude, longitude]).setRadius(accuracy);
      else accuracyRef.current = window.L.circle([latitude, longitude], { radius: accuracy, color: "#38a5ff", fillColor: "#38a5ff", fillOpacity: 0.12, weight: 2 }).addTo(mapRef.current);
    } else if (accuracyRef.current) { mapRef.current.removeLayer(accuracyRef.current); accuracyRef.current = null; }
  }, [latitude, longitude, accuracy]);
  return <div className="location-map-shell">
    <div className="location-map-switch" role="group" aria-label="Map type">
      <button type="button" className={mapMode === "street" ? "active" : ""} onClick={() => setMapMode("street")}>Map</button>
      <button type="button" className={mapMode === "satellite" ? "active" : ""} onClick={() => setMapMode("satellite")}>Satellite</button>
    </div>
    <div ref={mapElement} className="location-leaflet-map" aria-label="Shared device location map" />
    <div className="location-map-attribution">{mapMode === "satellite" ? "Satellite imagery © Esri, Maxar and contributors" : "© OpenStreetMap contributors"}</div>
  </div>;
}

function SafeZoneMap({ latitude, longitude, radius, onPick }: {
  latitude: number; longitude: number; radius: number; onPick: (lat: number, lng: number) => void;
}) {
  const [mapMode, setMapMode] = useState<"street" | "satellite">("satellite");
  const layerRef = useRef<{ street: any; satellite: any } | null>(null);
  const mapElement = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<any>(null);
  const markerRef = useRef<any>(null);
  const circleRef = useRef<any>(null);
  const onPickRef = useRef(onPick);
  onPickRef.current = onPick;

  useEffect(() => {
    let disposed = false;
    const setup = () => {
      if (disposed || !mapElement.current || !window.L || mapRef.current) return;
      const L = window.L;
      const map = L.map(mapElement.current).setView([latitude, longitude], 14);
      const street = L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", {
        maxZoom: 19, attribution: '&copy; OpenStreetMap contributors'
      });
      const satellite = L.tileLayer("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}", {
        maxZoom: 19, attribution: 'Satellite imagery &copy; Esri, Maxar and contributors'
      });
      satellite.addTo(map);
      const marker = L.marker([latitude, longitude]).addTo(map);
      const circle = L.circle([latitude, longitude], { radius, color: "#38a5ff", fillColor: "#38a5ff", fillOpacity: 0.13 }).addTo(map);
      map.on("click", (event: any) => {
        const lat = event.latlng.lat as number;
        const lng = event.latlng.lng as number;
        marker.setLatLng([lat, lng]);
        circle.setLatLng([lat, lng]);
        onPickRef.current(lat, lng);
      });
      mapRef.current = map; markerRef.current = marker; circleRef.current = circle;
      layerRef.current = { street, satellite };
      window.setTimeout(() => map.invalidateSize(), 100);
    };
    if (window.L) setup();
    else {
      const existing = document.querySelector<HTMLScriptElement>('script[data-familytrack-leaflet]');
      const script = existing ?? document.createElement("script");
      if (!existing) {
        script.src = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.js";
        script.async = true;
        script.dataset.familytrackLeaflet = "true";
        document.head.appendChild(script);
      }
      script.addEventListener("load", setup);
    }
    return () => { disposed = true; if (mapRef.current) { mapRef.current.remove(); mapRef.current = null; markerRef.current = null; circleRef.current = null; layerRef.current = null; } };
  }, []);

  useEffect(() => {
    if (!mapRef.current || !layerRef.current) return;
    const { street, satellite } = layerRef.current;
    if (mapMode === "satellite") { mapRef.current.removeLayer(street); satellite.addTo(mapRef.current); }
    else { mapRef.current.removeLayer(satellite); street.addTo(mapRef.current); }
  }, [mapMode]);

  useEffect(() => {
    if (!mapRef.current || !markerRef.current || !circleRef.current) return;
    markerRef.current.setLatLng([latitude, longitude]);
    circleRef.current.setLatLng([latitude, longitude]).setRadius(radius);
  }, [latitude, longitude, radius]);

  return <div className="safe-zone-map-shell">
    <div className="location-map-switch" role="group" aria-label="Safe zone map type">
      <button type="button" className={mapMode === "street" ? "active" : ""} onClick={() => setMapMode("street")}>Map</button>
      <button type="button" className={mapMode === "satellite" ? "active" : ""} onClick={() => setMapMode("satellite")}>Satellite</button>
    </div>
    <div ref={mapElement} className="safe-zone-map" aria-label="Select safe zone centre by tapping the map" />
    <div className="location-map-attribution">{mapMode === "satellite" ? "Satellite imagery © Esri, Maxar and contributors" : "© OpenStreetMap contributors"}</div>
  </div>;
}

export default function App() {
  const [session, setSession] = useState<Session | null>(null);
  const [authLoading, setAuthLoading] = useState(true);
  const [authMode, setAuthMode] = useState<"login" | "signup" | "reset">("login");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [authMessage, setAuthMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  const [families, setFamilies] = useState<Family[]>([]);
  const [familyId, setFamilyId] = useState("");
  const [familyName, setFamilyName] = useState("");
  const [devices, setDevices] = useState<Device[]>([]);
  const [events, setEvents] = useState<UsageEvent[]>([]);
  const [locations, setLocations] = useState<LocationPoint[]>([]);
  const [alerts, setAlerts] = useState<SafetyAlert[]>([]);
  const [screenEvents, setScreenEvents] = useState<ScreenEvent[]>([]);
  const [batteryHistory, setBatteryHistory] = useState<BatteryPoint[]>([]);
  const [safeZones, setSafeZones] = useState<SafeZone[]>([]);
  const [safeZoneName, setSafeZoneName] = useState("Home");
  const [safeZonePlaceQuery, setSafeZonePlaceQuery] = useState("");
  const [safeZonePlaceBusy, setSafeZonePlaceBusy] = useState(false);
  const [safeZonePlaceMessage, setSafeZonePlaceMessage] = useState("");
  const [safeZoneDeviceId, setSafeZoneDeviceId] = useState("all");
  const [safeZoneLatitude, setSafeZoneLatitude] = useState("25.7191209");
  const [safeZoneLongitude, setSafeZoneLongitude] = useState("89.4247919");
  const [safeZoneRadius, setSafeZoneRadius] = useState("2000");
  const [mapDeviceId, setMapDeviceId] = useState("");
  const [pairingCode, setPairingCode] = useState("");
  const [pairingExpiry, setPairingExpiry] = useState("");
  const [renameDeviceId, setRenameDeviceId] = useState("");
  const [renameDeviceName, setRenameDeviceName] = useState("");
  const [screenPage, setScreenPage] = useState(0);
  const [devicePage, setDevicePage] = useState(0);
  const [safeZonePage, setSafeZonePage] = useState(0);
  const [usagePage, setUsagePage] = useState(0);
  const [alertPage, setAlertPage] = useState(0);
  const [alertFilter, setAlertFilter] = useState<"all" | "unread" | "read">("all");
  const [locationPage, setLocationPage] = useState(0);
  const [summaryPage, setSummaryPage] = useState(0);
  const [clockNow, setClockNow] = useState(Date.now());

  useEffect(() => {
    const timer = window.setInterval(() => setClockNow(Date.now()), 30_000);
    return () => window.clearInterval(timer);
  }, []);

  useEffect(() => {
    supabase.auth.getSession().then(({ data }) => {
      setSession(data.session);
      setAuthLoading(false);
    });
    const { data } = supabase.auth.onAuthStateChange((_event, nextSession) => {
      setSession(nextSession);
    });
    return () => data.subscription.unsubscribe();
  }, []);

  const loadFamilies = useCallback(async () => {
    const { data, error: queryError } = await supabase
      .from("families")
      .select("id, name, created_at")
      .order("created_at", { ascending: true });
    if (queryError) throw queryError;
    const nextFamilies = (data ?? []) as Family[];
    setFamilies(nextFamilies);
    setFamilyId((current) => nextFamilies.some((family) => family.id === current)
      ? current
      : nextFamilies[0]?.id ?? "");
  }, []);

  const familyLoadRef = useRef(new Map<string, Promise<void>>());

  const loadFamilyData = useCallback((id: string) => {
    const inFlight = familyLoadRef.current.get(id);
    if (inFlight) return inFlight;

    const request = (async () => {
      const sevenDaysAgo = new Date(Date.now() - 7 * 24 * 60 * 60 * 1000).toISOString();

      // Run dashboard reads sequentially to avoid exhausting the Supabase
      // PostgREST connection pool when refresh, realtime and polling overlap.
      const deviceResult = await supabase.from("devices")
        .select("id, device_name, is_online, sharing_enabled, location_permission, location_services_enabled, connectivity_state, battery_percent, battery_charging, last_seen_at, last_location_at")
        .eq("family_id", id)
        .is("revoked_at", null)
        .order("created_at", { ascending: false });
      if (deviceResult.error) throw deviceResult.error;

      const eventResult = await supabase.from("app_usage_events")
        .select("id, device_id, app_label, package_name, event_type, event_at")
        .eq("family_id", id)
        .gte("event_at", sevenDaysAgo)
        .order("event_at", { ascending: false })
        .limit(500);
      if (eventResult.error) throw eventResult.error;

      const locationResult = await supabase.from("locations")
        .select("id, device_id, recorded_at, latitude, longitude, accuracy_m")
        .eq("family_id", id)
        .gte("recorded_at", sevenDaysAgo)
        .order("recorded_at", { ascending: false })
        .limit(250);
      if (locationResult.error) throw locationResult.error;

      const alertResult = await supabase.from("alerts")
        .select("id, device_id, alert_type, message, created_at, read_at")
        .eq("family_id", id)
        .gte("created_at", sevenDaysAgo)
        .order("created_at", { ascending: false })
        .limit(30);
      if (alertResult.error) throw alertResult.error;

      const screenResult = await supabase.from("screen_events")
        .select("id, device_id, event_type, event_at")
        .eq("family_id", id)
        .gte("event_at", sevenDaysAgo)
        .order("event_at", { ascending: false })
        .limit(200);
      if (screenResult.error) throw screenResult.error;

      const batteryResult = await supabase.from("battery_history")
        .select("id, device_id, battery_percent, charging, recorded_at")
        .eq("family_id", id)
        .gte("recorded_at", sevenDaysAgo)
        .order("recorded_at", { ascending: false })
        .limit(100);
      if (batteryResult.error) throw batteryResult.error;

      const safeZoneResult = await supabase.from("safe_zones")
        .select("id, device_id, name, center_latitude, center_longitude, radius_m, enabled")
        .eq("family_id", id)
        .order("created_at", { ascending: false });
      if (safeZoneResult.error) throw safeZoneResult.error;

      setAlerts((alertResult.data ?? []) as SafetyAlert[]);
      setScreenEvents((screenResult.data ?? []) as ScreenEvent[]);
      setBatteryHistory((batteryResult.data ?? []) as BatteryPoint[]);
      setSafeZones((safeZoneResult.data ?? []) as SafeZone[]);
      setDevices((deviceResult.data ?? []) as Device[]);
      setEvents((eventResult.data ?? []) as UsageEvent[]);
      setLocations((locationResult.data ?? []) as LocationPoint[]);
      const nextLocations = (locationResult.data ?? []) as LocationPoint[];
      if (nextLocations.length > 0) {
        setMapDeviceId((current) => nextLocations.some((point) => point.device_id === current)
          ? current
          : nextLocations[0].device_id);
      }
    })();

    familyLoadRef.current.set(id, request);
    const cleanup = () => {
      if (familyLoadRef.current.get(id) === request) familyLoadRef.current.delete(id);
    };
    void request.then(cleanup, cleanup);
    return request;
  }, []);

  useEffect(() => {
    if (!session) {
      setFamilies([]);
      setDevices([]);
      setEvents([]);
      setLocations([]);
      setAlerts([]);
      setScreenEvents([]);
      setSafeZones([]);
      return;
    }
    loadFamilies().catch((reason) => setError(readableError(reason)));
  }, [session, loadFamilies]);

  useEffect(() => {
    if (!familyId) {
      setDevices([]);
      setEvents([]);
      setLocations([]);
      setAlerts([]);
      setScreenEvents([]);
      setSafeZones([]);
      return;
    }
    loadFamilyData(familyId).catch((reason) => setError(readableError(reason)));
    const channel = supabase.channel(`family-dashboard-${familyId}`)
      .on("postgres_changes", { event: "*", schema: "public", table: "devices", filter: `family_id=eq.${familyId}` }, () => {
        loadFamilyData(familyId).catch((reason) => setError(readableError(reason)));
      })
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "app_usage_events", filter: `family_id=eq.${familyId}` }, () => {
        loadFamilyData(familyId).catch((reason) => setError(readableError(reason)));
      })
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "locations", filter: `family_id=eq.${familyId}` }, () => {
        loadFamilyData(familyId).catch((reason) => setError(readableError(reason)));
      })
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "alerts", filter: `family_id=eq.${familyId}` }, () => {
        loadFamilyData(familyId).catch((reason) => setError(readableError(reason)));
      })
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "screen_events", filter: `family_id=eq.${familyId}` }, () => {
        loadFamilyData(familyId).catch((reason) => setError(readableError(reason)));
      })
      .on("postgres_changes", { event: "*", schema: "public", table: "safe_zones", filter: `family_id=eq.${familyId}` }, () => {
        loadFamilyData(familyId).catch((reason) => setError(readableError(reason)));
      })
      .subscribe();
    return () => { void supabase.removeChannel(channel); };
  }, [familyId, loadFamilyData]);

  useEffect(() => {
    if (!familyId) return;
    const timer = window.setInterval(() => {
      loadFamilyData(familyId).catch((reason) => setError(readableError(reason)));
    }, 30000);
    return () => window.clearInterval(timer);
  }, [familyId, loadFamilyData]);

  const latestByDevice = useMemo(() => {
    const latest = new Map<string, UsageEvent>();
    for (const event of events) {
      if (!latest.has(event.device_id)) latest.set(event.device_id, event);
    }
    return latest;
  }, [events]);

  const usageSummary = useMemo(() => {
    const sessions = new Map<string, { deviceId: string; packageName: string; appLabel: string; totalMs: number; startedAt: number | null }>();
    const ordered = [...events].sort((a, b) => new Date(a.event_at).getTime() - new Date(b.event_at).getTime());
    for (const event of ordered) {
      const key = `${event.device_id}:${event.package_name}`;
      const current = sessions.get(key) ?? {
        deviceId: event.device_id,
        packageName: event.package_name,
        appLabel: event.app_label || event.package_name,
        totalMs: 0,
        startedAt: null,
      };
      const timestamp = new Date(event.event_at).getTime();
      if (event.event_type === "foreground") {
        if (current.startedAt != null && timestamp > current.startedAt) {
          current.totalMs += timestamp - current.startedAt;
        }
        current.startedAt = timestamp;
      } else if (current.startedAt != null) {
        current.totalMs += Math.max(0, timestamp - current.startedAt);
        current.startedAt = null;
      }
      sessions.set(key, current);
    }
    const now = Date.now();
    return [...sessions.values()]
      .map((item) => ({
        ...item,
        totalMs: item.totalMs + (item.startedAt == null ? 0 : Math.max(0, now - item.startedAt)),
      }))
      .filter((item) => item.totalMs > 0)
      .sort((a, b) => b.totalMs - a.totalMs)
      .slice(0, 8);
  }, [events]);

  const latestScreenEventByDevice = useMemo(() => {
    const latest = new Map<string, ScreenEvent>();
    for (const event of screenEvents) {
      const previous = latest.get(event.device_id);
      if (!previous || new Date(event.event_at).getTime() > new Date(previous.event_at).getTime()) latest.set(event.device_id, event);
    }
    return latest;
  }, [screenEvents]);

  const screenSessions = useMemo<ScreenSession[]>(() => {
    const byDevice = new Map<string, ScreenEvent[]>();
    for (const event of screenEvents) {
      const list = byDevice.get(event.device_id) ?? [];
      list.push(event);
      byDevice.set(event.device_id, list);
    }
    const sessions: ScreenSession[] = [];
    for (const [deviceId, list] of byDevice) {
      const ordered = [...list].sort((a, b) => new Date(a.event_at).getTime() - new Date(b.event_at).getTime());
      let startedAt: string | null = null;
      for (const event of ordered) {
        if (event.event_type === "screen_on") {
          if (startedAt == null) startedAt = event.event_at;
        } else if (startedAt != null) {
          sessions.push({ deviceId, startedAt, endedAt: event.event_at, durationMs: Math.max(0, new Date(event.event_at).getTime() - new Date(startedAt).getTime()) });
          startedAt = null;
        }
      }
      if (startedAt != null) sessions.push({ deviceId, startedAt, endedAt: null, durationMs: Math.max(0, clockNow - new Date(startedAt).getTime()) });
    }
    return sessions.sort((a, b) => new Date(b.startedAt).getTime() - new Date(a.startedAt).getTime());
  }, [screenEvents]);

  const latestScreenSessionByDevice = useMemo(() => {
    const latest = new Map<string, ScreenSession>();
    for (const session of screenSessions) if (!latest.has(session.deviceId)) latest.set(session.deviceId, session);
    return latest;
  }, [screenSessions]);

  const dailyScreenTime = useMemo(() => {
    const days = Array.from({ length: 7 }, (_, index) => {
      const date = new Date();
      date.setHours(0, 0, 0, 0);
      date.setDate(date.getDate() - (6 - index));
      return { key: date.toLocaleDateString(), label: date.toLocaleDateString(undefined, { weekday: "short" }), totalMs: 0 };
    });
    const byKey = new Map(days.map((day) => [day.key, day]));
    for (const session of screenSessions) {
      const key = new Date(session.startedAt).toLocaleDateString();
      const day = byKey.get(key);
      if (day) day.totalMs += session.durationMs;
    }
    return days;
  }, [screenSessions]);

  const maxDailyScreenMs = Math.max(1, ...dailyScreenTime.map((day) => day.totalMs));
  const maxAppUsageMs = Math.max(1, ...usageSummary.map((item) => item.totalMs));

  const unreadAlerts = useMemo(() => alerts.filter((alert) => alert.read_at == null).length, [alerts]);
  const filteredAlerts = useMemo(() => alerts.filter((alert) => alertFilter === "all" || (alertFilter === "unread" ? alert.read_at == null : alert.read_at != null)), [alerts, alertFilter]);

  const mapDevices = useMemo(
    () => devices.filter((device) => locations.some((point) => point.device_id === device.id)),
    [devices, locations],
  );
  const selectedLocation = useMemo(
    () => locations.find((point) => point.device_id === mapDeviceId) ?? locations[0] ?? null,
    [locations, mapDeviceId],
  );

  async function handleAuth(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError("");
    setAuthMessage("");
    try {
      if (authMode === "signup") {
        const { data, error: authError } = await supabase.auth.signUp({ email, password });
        if (authError) throw authError;
        setAuthMessage(data.session
          ? "Account created. You are signed in."
          : "Account created. Check your email to confirm your address, then sign in.");
      } else if (authMode === "reset") {
        const { error: authError } = await supabase.auth.resetPasswordForEmail(email, {
          redirectTo: window.location.origin,
        });
        if (authError) throw authError;
        setAuthMessage("If an account exists for this email, a password reset link has been sent.");
      } else {
        const { error: authError } = await supabase.auth.signInWithPassword({ email, password });
        if (authError) throw authError;
      }
    } catch (reason) {
      setError(readableError(reason));
    } finally {
      setBusy(false);
    }
  }

  async function createFamily(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!familyName.trim()) return;
    setBusy(true);
    setError("");
    try {
      const { data, error: insertError } = await supabase
        .rpc("create_family", { p_name: familyName.trim() })
        .single();
      if (insertError) throw insertError;
      const created = data as Family;
      setFamilies((current) => [...current, created]);
      setFamilyId(created.id);
      setFamilyName("");
    } catch (reason) {
      setError(readableError(reason));
    } finally {
      setBusy(false);
    }
  }

  async function createPairingCode() {
    if (!familyId) return;
    setBusy(true);
    setError("");
    setPairingCode("");
    try {
      const { data, error: functionError } = await supabase.functions.invoke("device-pairing", {
        body: { action: "create", family_id: familyId },
      });
      if (functionError) throw functionError;
      if (!data?.pairing_code || !data?.expires_at) throw new Error("The server returned an incomplete pairing invitation.");
      setPairingCode(data.pairing_code);
      setPairingExpiry(data.expires_at);
    } catch (reason) {
      setError(readableError(reason));
    } finally {
      setBusy(false);
    }
  }

  async function disconnectDevice(device: Device) {
    const confirmed = window.confirm(`Disconnect "${device.device_name}"? It will stop appearing as a connected device and the server will reject future uploads. Existing history will be retained.`);
    if (!confirmed) return;
    setBusy(true);
    setError("");
    try {
      const revokedAt = new Date().toISOString();
      const { error: revokeError } = await supabase
        .from("devices")
        .update({ revoked_at: revokedAt, sharing_enabled: false, is_online: false, connectivity_state: "offline" })
        .eq("id", device.id)
        .eq("family_id", familyId)
        .is("revoked_at", null);
      if (revokeError) throw revokeError;
      await loadFamilyData(familyId);
    } catch (reason) {
      setError(readableError(reason));
    } finally {
      setBusy(false);
    }
  }

  async function permanentlyDeleteDevice(device: Device) {
    const confirmed = window.confirm(`Permanently delete "${device.device_name}" and its linked location, app-usage, screen-event and safe-zone records? This cannot be undone. Existing alerts may remain without a linked device name.`);
    if (!confirmed) return;
    setBusy(true);
    setError("");
    try {
      const { error: deleteError } = await supabase
        .from("devices")
        .delete()
        .eq("id", device.id)
        .eq("family_id", familyId);
      if (deleteError) throw deleteError;
      await loadFamilyData(familyId);
    } catch (reason) {
      setError(readableError(reason));
    } finally {
      setBusy(false);
    }
  }

  async function renameDevice(event: FormEvent<HTMLFormElement>, deviceId: string) {
    event.preventDefault();
    const nextName = renameDeviceName.trim();
    if (!nextName || nextName.length > 120) {
      setError("Device name must be between 1 and 120 characters.");
      return;
    }
    setBusy(true);
    setError("");
    try {
      const { error: renameError } = await supabase
        .from("devices")
        .update({ device_name: nextName })
        .eq("id", deviceId);
      if (renameError) throw renameError;
      setRenameDeviceId("");
      setRenameDeviceName("");
      await loadFamilyData(familyId);
    } catch (reason) {
      setError(readableError(reason));
    } finally {
      setBusy(false);
    }
  }

  async function markAlertRead(alertId: string) {
    if (!familyId) return;
    setError("");
    const readAt = new Date().toISOString();
    const { error: updateError } = await supabase.from("alerts").update({ read_at: readAt }).eq("id", alertId).eq("family_id", familyId).is("read_at", null);
    if (updateError) { setError(readableError(updateError)); return; }
    setAlerts((current) => current.map((alert) => alert.id === alertId ? { ...alert, read_at: readAt } : alert));
  }

  async function markAllAlertsRead() {
    if (!familyId || unreadAlerts === 0) return;
    setBusy(true);
    setError("");
    const readAt = new Date().toISOString();
    const { error: updateError } = await supabase.from("alerts").update({ read_at: readAt }).eq("family_id", familyId).is("read_at", null);
    if (updateError) setError(readableError(updateError));
    else setAlerts((current) => current.map((alert) => alert.read_at == null ? { ...alert, read_at: readAt } : alert));
    setBusy(false);
  }

  async function findSafeZonePlace() {
    const query = safeZonePlaceQuery.trim();
    if (!query) {
      setSafeZonePlaceMessage("Enter a place name, address or postal code.");
      return;
    }
    setSafeZonePlaceBusy(true);
    setSafeZonePlaceMessage("");
    try {
      const plusCodeMatch = query.match(/(?:[23456789CFGHJMPQRVWX]{2,8}\+{1}[23456789CFGHJMPQRVWX]{2,}|[23456789CFGHJMPQRVWX]{4,8}\+{1}[23456789CFGHJMPQRVWX]{2,3})/i);
      if (plusCodeMatch) {
        const code = plusCodeMatch[0].toUpperCase();
        let fullCode = code;
        if (isShort(code)) {
          const locality = query.replace(plusCodeMatch[0], "").replace(/^[,\s]+|[,\s]+$/g, "");
          if (!locality) throw new Error("This is a short Plus Code. Add a nearby area, e.g. Q9FX+QH, Shahidbag.");
          const localityResponse = await fetch(`https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q=${encodeURIComponent(locality + ", Bangladesh")}`);
          if (!localityResponse.ok) throw new Error("Could not resolve the nearby area for this short Plus Code.");
          const localityResults = await localityResponse.json() as Array<{ lat: string; lon: string; display_name?: string }>;
          if (!localityResults[0]) throw new Error("Could not find nearby area " + locality + ". Try a fuller locality name.");
          fullCode = recoverNearest(code, Number(localityResults[0].lat), Number(localityResults[0].lon));
        } else if (!isFull(code)) {
          throw new Error("That Plus Code format is not valid. Check the code and try again.");
        }
        const area = decode(fullCode);
        setSafeZoneLatitude(area.latitudeCenter.toFixed(7));
        setSafeZoneLongitude(area.longitudeCenter.toFixed(7));
        setSafeZonePlaceMessage("Plus Code selected: " + fullCode + ". Review the satellite marker and radius before saving.");
        return;
      }
      const searchQuery = query + (/bangladesh/i.test(query) ? "" : ", Bangladesh");
      const response = await fetch(`https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q=${encodeURIComponent(searchQuery)}`);
      if (!response.ok) throw new Error("Place search is temporarily unavailable. Try again or tap the map.");
      const results = await response.json() as Array<{ lat: string; lon: string; display_name?: string }>;
      const match = results[0];
      if (!match) {
        setSafeZonePlaceMessage("No matching place found. Try a fuller address, Plus Code or postal code.");
        return;
      }
      setSafeZoneLatitude(Number(match.lat).toFixed(7));
      setSafeZoneLongitude(Number(match.lon).toFixed(7));
      setSafeZonePlaceMessage(match.display_name ? "Selected: " + match.display_name : "Place selected. Review the map marker before saving.");
    } catch (reason) {
      setSafeZonePlaceMessage(readableError(reason));
    } finally {
      setSafeZonePlaceBusy(false);
    }
  }

  async function createSafeZone(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const latitude = Number(safeZoneLatitude);
    const longitude = Number(safeZoneLongitude);
    const radius = Number(safeZoneRadius);
    const targetDevices = safeZoneDeviceId === "all" ? devices : devices.filter((device) => device.id === safeZoneDeviceId);
    if (!familyId || targetDevices.length === 0 || !safeZoneName.trim() ||
        !Number.isFinite(latitude) || latitude < -90 || latitude > 90 ||
        !Number.isFinite(longitude) || longitude < -180 || longitude > 180 ||
        !Number.isInteger(radius) || radius < 50 || radius > 10000) {
      setError("Choose at least one paired device, a name, valid map coordinates and a radius from 50 to 10,000 metres.");
      return;
    }
    setBusy(true);
    setError("");
    try {
      const { error: insertError } = await supabase.from("safe_zones").insert(
        targetDevices.map((device) => ({
          family_id: familyId,
          device_id: device.id,
          name: safeZoneName.trim(),
          center_latitude: latitude,
          center_longitude: longitude,
          radius_m: radius,
          enabled: true,
        }))
      );
      if (insertError) throw insertError;
      setSafeZoneName("");
      setSafeZoneLatitude("");
      setSafeZoneLongitude("");
      await loadFamilyData(familyId);
    } catch (reason) {
      setError(readableError(reason));
    } finally {
      setBusy(false);
    }
  }

  async function deleteSafeZone(id: string) {
    setBusy(true);
    setError("");
    try {
      const { error: deleteError } = await supabase.from("safe_zones").delete().eq("id", id).eq("family_id", familyId);
      if (deleteError) throw deleteError;
      setSafeZones((current) => current.filter((zone) => zone.id !== id));
    } catch (reason) {
      setError(readableError(reason));
    } finally {
      setBusy(false);
    }
  }

  function exportFamilyData() {
    if (!selectedFamily) return;
    const payload = {
      export_version: 1,
      exported_at: new Date().toISOString(),
      family: selectedFamily,
      note: "This export contains the records currently loaded in the dashboard. Activity is limited to the latest 500 app-usage events, 250 locations, 30 alerts and 30 screen events.",
      devices,
      locations,
      app_usage_events: events,
      screen_events: screenEvents,
      alerts,
      safe_zones: safeZones,
    };
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = `familytrack-${selectedFamily.name.trim().toLowerCase().replace(/[^a-z0-9]+/g, "-")}-export-${new Date().toISOString().slice(0, 10)}.json`;
    document.body.appendChild(link);
    link.click();
    link.remove();
    URL.revokeObjectURL(url);
  }

  async function signOut() {
    await supabase.auth.signOut();
    setPairingCode("");
    setPairingExpiry("");
  }

  if (authLoading) return <main className="center-screen"><div className="loader" />Loading FamilyTrack…</main>;

  if (!isSupabaseConfigured) {
    return <main className="center-screen"><section className="auth-card">
      <div className="brand-mark">FT</div><h1>Connect FamilyTrack</h1>
      <p className="muted">Add the Supabase URL and publishable key to your local <code>.env</code> file.</p>
      <pre>VITE_SUPABASE_URL=…{"\n"}VITE_SUPABASE_PUBLISHABLE_KEY=…</pre>
    </section></main>;
  }

  if (!session) {
    return <main className="center-screen">
      <section className="auth-card">
        <div className="brand-mark">FT</div>
        <p className="eyebrow">FAMILY SAFETY, WITH CONSENT</p>
        <h1>{authMode === "signup" ? "Create your account" : authMode === "reset" ? "Reset password" : "Welcome back"}</h1>
        <p className="muted">Sign in to manage your family devices and safety settings.</p>
        <form onSubmit={handleAuth} className="form-stack">
          <label>Email address<input type="email" autoComplete="email" required value={email} onChange={(event) => setEmail(event.target.value)} placeholder="you@example.com" /></label>
          {authMode !== "reset" && <label>Password<input type="password" autoComplete={authMode === "signup" ? "new-password" : "current-password"} minLength={8} required value={password} onChange={(event) => setPassword(event.target.value)} placeholder="At least 8 characters" /></label>}
          <button className="primary-button" disabled={busy}>{busy ? "Please wait…" : authMode === "signup" ? "Create account" : authMode === "reset" ? "Send reset link" : "Sign in"}</button>
        </form>
        {authMessage && <p className="notice success">{authMessage}</p>}
        {error && <p className="notice error">{error}</p>}
        <div className="auth-links">
          {authMode !== "login" && <button className="text-button" onClick={() => { setAuthMode("login"); setError(""); setAuthMessage(""); }}>Back to sign in</button>}
          {authMode === "login" && <><button className="text-button" onClick={() => setAuthMode("signup")}>Create account</button><button className="text-button" onClick={() => setAuthMode("reset")}>Forgot password?</button></>}
        </div>
      </section>
    </main>;
  }

  const selectedFamily = families.find((family) => family.id === familyId);

  return <main className="app-shell">
    <header className="topbar">
      <div className="brand"><div className="brand-mark small">FT</div><span>FamilyTrack</span></div>
      <div className="account-area"><span className="account-email">{session.user.email}</span><button className="secondary-button compact" onClick={signOut}>Sign out</button></div>
    </header>

    <section className="welcome-row">
      <div><p className="eyebrow">FAMILY DASHBOARD</p><h1>Your family, connected.</h1><p className="muted">Your family devices, location updates and safety alerts, all in one place.</p></div>
      <span className="privacy-pill"><span className="dot" /> Family space active</span>
    </section>

    {error && <p className="notice error">{error}</p>}

    {families.length > 0 && <section className="toolbar-card">
      <div><label htmlFor="family-select">Active family</label><select id="family-select" value={familyId} onChange={(event) => { setFamilyId(event.target.value); setPairingCode(""); }}><option value="">Choose family</option>{families.map((family) => <option key={family.id} value={family.id}>{family.name}</option>)}</select></div>
      <div className="toolbar-actions"><button className="secondary-button" onClick={() => loadFamilyData(familyId).catch((reason) => setError(readableError(reason)))} disabled={!familyId}>↻ Refresh data</button><button className="secondary-button" disabled={!familyId} onClick={exportFamilyData}>↓ Export data</button><button className="primary-button" disabled={!familyId || busy} onClick={createPairingCode}>＋ Add device</button></div>
    </section>}

    {selectedFamily && <nav className="dashboard-nav" aria-label="Dashboard sections">
      <a href="#overview">Overview</a>
      <a href="#locations">Locations</a>
      <a href="#devices">Devices</a>
      <a href="#safe-zones">Safe zones</a>
      <a href="#alerts">Alerts</a>
      <a href="#activity">Activity</a>
    </nav>}

    {selectedFamily && <section className="safety-hero">
      <div className="safety-summary">
        <div className="safety-summary-heading"><span className="safety-shield">✓</span><div><p className="eyebrow">SAFETY OVERVIEW</p><h2>{devices.length > 0 && devices.every((device) => device.last_seen_at && Date.now() - new Date(device.last_seen_at).getTime() < 25 * 60 * 1000 && device.connectivity_state !== "offline") ? "Your family devices are checking in" : "Your family safety overview"}</h2><p>Quick view of device connection, battery and recent activity.</p></div></div>
        <div className="safety-mini-stats">
          <div><span>Devices</span><strong>{devices.length}</strong><small>Paired devices</small></div>
          <div><span>Recently online</span><strong>{devices.filter((device) => device.last_seen_at && Date.now() - new Date(device.last_seen_at).getTime() < 25 * 60 * 1000 && device.connectivity_state !== "offline").length}</strong><small>Checked in recently</small></div>
          <div><span>Unread alerts</span><strong>{unreadAlerts}</strong><small>Need attention</small></div>
        </div>
      </div>
      <div className="safety-emergency">
        <span className="emergency-label">EMERGENCY</span><strong>Safety alerts</strong><b>{unreadAlerts}</b><small>Unread alerts</small><a href="#alerts">View alert inbox ↗</a>
      </div>
    </section>}

    {families.length === 0 && <section className="empty-card">
      <div className="empty-icon">⌂</div><h2>Create your first family</h2><p className="muted">A family space lets you invite a device owner to connect after reviewing and accepting the sharing options.</p>
      <form className="inline-form" onSubmit={createFamily}><input value={familyName} onChange={(event) => setFamilyName(event.target.value)} maxLength={120} placeholder="e.g. Rahman Family" required /><button className="primary-button" disabled={busy}>Create family</button></form>
    </section>}

    {families.length > 0 && !familyId && <section className="empty-card"><h2>Select a family</h2><p className="muted">Choose a family space to view its paired devices.</p></section>}

    {selectedFamily && <>
      <section id="overview" className="live-overview">
        <div className="section-heading"><div><p className="eyebrow">LIVE DEVICE OVERVIEW</p><h2>Family status at a glance</h2><p className="muted small-text">Activity, locations and alerts below show the latest 7 days. Older records remain in the database.</p></div><span className="muted small-text">Realtime + 30-second refresh</span></div>
        {devices.length === 0 ? <p className="muted small-text">Pair a device to see its live status.</p> : <div className="overview-grid">{devices.map((device) => {
          const latestApp = latestByDevice.get(device.id);
          const lastScreen = screenEvents.find((event) => event.device_id === device.id);
          const screenSession = latestScreenSessionByDevice.get(device.id);
          const latestSos = alerts.find((alert) => alert.device_id === device.id && alert.alert_type === "sos");
          const screenState = lastScreen ? (lastScreen.event_type === "screen_on" ? "ON" : "OFF") : "Unknown";
          const seenFresh = device.last_seen_at != null && Date.now() - new Date(device.last_seen_at).getTime() < 25 * 60 * 1000;
          const statusText = seenFresh ? (device.connectivity_state === "offline" ? "Last reported offline" : "Recently checked in") : "No recent check-in";
          const fresh = isLocationFresh(device.last_location_at);
          return <article className="overview-card" key={device.id}>
            <div className="overview-card-head"><strong>{device.device_name}</strong><span className={seenFresh && device.connectivity_state !== "offline" ? "status online" : "status stale"}><i />{statusText}</span></div>
            <div className="overview-metrics">
              <div><span>Screen</span><strong>{screenState}</strong></div>
              <div><span>Last screen session</span><strong>{screenSession ? formatDuration(screenSession.durationMs) : "No session yet"}</strong></div>
              <div><span>Latest reported app</span><strong>{latestApp?.app_label || latestApp?.package_name || "No recent event"}</strong></div>
              <div><span>Location</span><strong className={fresh && device.sharing_enabled ? "metric-good" : "metric-muted"}>{device.sharing_enabled ? (fresh ? "LIVE" : "ON · STALE") : "OFF"}</strong></div>
              <div><span>Battery</span><strong>{device.battery_percent == null ? "—" : `${device.battery_percent}%`}</strong></div>
              <div><span>GPS</span><strong>{device.location_services_enabled == null ? "Unknown" : device.location_services_enabled ? "ON" : "OFF"}</strong></div>
              <div><span>Last location</span><strong>{device.last_location_at ? durationSince(device.last_location_at) : "Not reported"}</strong></div>
              <div><span>Urgent SOS</span><strong className={latestSos ? "metric-good" : "metric-muted"}>{latestSos ? durationSince(latestSos.created_at) : "None"}</strong></div>
            </div>
          </article>;
        })}</div>}
      </section>
      <section className="panel sync-health-panel" aria-labelledby="sync-health-title">
        <p className="eyebrow">SYNC HEALTH</p>
        <div className="alert-heading-row"><div><h3 id="sync-health-title">Device sync monitoring</h3><p className="muted small-text">Based on the latest timestamps reported by each paired device.</p></div><span className="count-pill">{devices.filter((device) => device.last_seen_at != null && Date.now() - new Date(device.last_seen_at).getTime() < 25 * 60 * 1000).length} recently seen</span></div>
        {devices.length === 0 ? <p className="muted small-text">No paired devices to monitor.</p> : <div className="event-list">{devices.map((device) => {
          const seenAge = device.last_seen_at ? Date.now() - new Date(device.last_seen_at).getTime() : Number.POSITIVE_INFINITY;
          const locationAge = device.last_location_at ? Date.now() - new Date(device.last_location_at).getTime() : Number.POSITIVE_INFINITY;
          const recentlySeen = seenAge < 25 * 60 * 1000;
          const locationFresh = locationAge < 3 * 60 * 1000;
          const status = !device.sharing_enabled ? "Sharing paused" : !recentlySeen ? "Device sync delayed" : !locationFresh ? "Location update delayed" : "Updates recent";
          const statusClass = !device.sharing_enabled ? "status offline" : recentlySeen && locationFresh ? "status online" : "status offline";
          return <div className="event-row" key={device.id}>
            <div><strong>{device.device_name}</strong><small>Last device check-in: {formatDate(device.last_seen_at)} · Last location: {formatDate(device.last_location_at)}</small></div>
            <span className={statusClass}><i />{status}</span>
          </div>;
        })}</div>}
        <p className="device-detail-footnote">A delayed timestamp can mean the phone is offline, has restricted background activity, has disabled location services, or has paused sharing. This status is an indicator, not proof of a failed upload.</p>
      </section>
      {pairingCode && <section className="pairing-card">
        <div><p className="eyebrow">ONE-TIME INVITATION</p><h2>Share this code with the device owner</h2><p className="muted">The owner must sign in on their Android phone, review the permissions and consent categories, then enter this code.</p></div>
        <div className="code-panel"><strong>{pairingCode}</strong><button className="secondary-button" onClick={() => navigator.clipboard.writeText(pairingCode)}>Copy code</button><small>Expires {formatDate(pairingExpiry)}</small></div>
      </section>}

      <section id="locations" className="location-panel">
        <div className="location-panel-heading">
          <div><p className="eyebrow">CONSENTED GPS UPDATES</p><h2>Live location map</h2><p className="muted small-text">Consented locations update automatically as new GPS points arrive. Switch between street map and satellite imagery.</p></div>
          {mapDevices.length > 0 && <label className="map-device-select">Device<select value={selectedLocation?.device_id ?? mapDevices[0].id} onChange={(event) => setMapDeviceId(event.target.value)}>{mapDevices.map((device) => <option key={device.id} value={device.id}>{device.device_name}</option>)}</select></label>}
        </div>
        {!selectedLocation ? <div className="map-empty"><h3>No location has been shared yet</h3><p className="muted">The device owner must grant location consent and press Start Location Sharing on their Android phone.</p></div> : <>
          <LocationMap latitude={selectedLocation.latitude} longitude={selectedLocation.longitude} accuracy={selectedLocation.accuracy_m} />
          <div className="location-map-meta">
            <span><strong>{mapDevices.find((device) => device.id === selectedLocation.device_id)?.device_name ?? "Device"}</strong><small>Last update: {formatDate(selectedLocation.recorded_at)}</small></span>
            <span><strong>{selectedLocation.latitude.toFixed(5)}, {selectedLocation.longitude.toFixed(5)}</strong><small>Accuracy: {selectedLocation.accuracy_m == null ? "Not reported" : `±${Math.round(selectedLocation.accuracy_m)} m`}</small></span>
            <a href={`https://www.openstreetmap.org/?mlat=${selectedLocation.latitude}&mlon=${selectedLocation.longitude}#map=16/${selectedLocation.latitude}/${selectedLocation.longitude}`} target="_blank" rel="noreferrer">Open full map ↗</a>
          </div>
        </>}
        {locations.length > 0 && <div className="location-history">
          <h3>Recent location history</h3>
          <div className="location-history-list">{locations.slice(locationPage * 5, locationPage * 5 + 5).map((point) => (
            <div className="location-history-row" key={point.id}>
              <div><strong>{devices.find((device) => device.id === point.device_id)?.device_name ?? "Device"}</strong><small>{formatDate(point.recorded_at)}</small></div>
              <span>{point.latitude.toFixed(5)}, {point.longitude.toFixed(5)}</span>
              <small>{point.accuracy_m == null ? "Accuracy unavailable" : `±${Math.round(point.accuracy_m)} m accuracy`}</small>
            </div>
          ))}</div>
          <PageControls page={locationPage} setPage={setLocationPage} total={locations.length} />
        </div>}
      </section>

      <section id="devices" className="section-heading"><div><p className="eyebrow">CONNECTED DEVICES</p><h2>{selectedFamily.name}</h2></div><span className="count-pill">{devices.length} devices</span></section>
      {devices.length === 0 ? <section className="empty-card compact-empty"><h3>No devices paired yet</h3><p className="muted">Create a one-time pairing code and let the device owner complete setup on their phone.</p></section> :
        <section className="device-grid">{devices.slice(devicePage * 5, devicePage * 5 + 5).map((device) => {
          const latest = latestByDevice.get(device.id);
          const lastSeenFresh = device.last_seen_at != null && Date.now() - new Date(device.last_seen_at).getTime() < 25 * 60 * 1000;
          const deviceOnline = device.is_online && device.connectivity_state !== "offline" && lastSeenFresh;
          const deviceStatusLabel = deviceOnline ? "Online" : lastSeenFresh && device.connectivity_state === "offline" ? "Last reported offline" : "No recent check-in";
          return <article className="device-card" key={device.id}>
            <div className="device-card-top"><div className="device-icon">▣</div><span className={deviceOnline ? "status online" : "status stale"}><i />{deviceStatusLabel}</span></div>
            <h3>{device.device_name}</h3>
            {renameDeviceId === device.id ? (
              <form className="device-rename-form" onSubmit={(event) => renameDevice(event, device.id)}>
                <label>Phone label<input value={renameDeviceName} onChange={(event) => setRenameDeviceName(event.target.value)} maxLength={120} required aria-label="Phone label" /></label>
                <div className="button-row">
                  <button className="primary-button" disabled={busy}>Save name</button>
                  <button type="button" className="secondary-button" disabled={busy} onClick={() => { setRenameDeviceId(""); setRenameDeviceName(""); }}>Cancel</button>
                </div>
              </form>
            ) : (
              <div className="device-label-row"><p className="muted small-text">Android device</p><button className="text-button" onClick={() => { setRenameDeviceId(device.id); setRenameDeviceName(device.device_name); }}>Rename phone</button></div>
            )}
            <div className="device-stats"><div><span>Screen</span><strong>{latestScreenEventByDevice.get(device.id) ? (latestScreenEventByDevice.get(device.id)!.event_type === "screen_on" ? "On" : "Off") : "Not reported"}</strong></div><div><span>Screen time</span><strong>{latestScreenSessionByDevice.get(device.id) ? formatDuration(latestScreenSessionByDevice.get(device.id)!.durationMs) : "—"}</strong></div><div><span>Sharing</span><strong>{device.sharing_enabled ? (isLocationFresh(device.last_location_at) ? "On" : "No recent update") : "Paused"}</strong></div><div><span>Battery</span><strong>{device.battery_percent == null ? "—" : `${device.battery_percent}%`}{device.battery_charging ? " ⚡" : ""}</strong></div><div><span>Location permission</span><strong>{device.location_permission}</strong></div><div><span>GPS services</span><strong>{device.location_services_enabled == null ? "Unknown" : device.location_services_enabled ? "On" : "Off"}</strong></div></div>
            <div className="device-footer"><span>Last screen event</span><strong>{latestScreenEventByDevice.get(device.id) ? `${latestScreenEventByDevice.get(device.id)!.event_type === "screen_on" ? "On" : "Off"} · ${formatDate(latestScreenEventByDevice.get(device.id)!.event_at)} (${durationSince(latestScreenEventByDevice.get(device.id)!.event_at)})` : "Not reported"}</strong></div>
            <div className="device-footer"><span>Last seen</span><strong>{formatDate(device.last_seen_at)}</strong></div>
            <div className="device-footer"><span>Last location</span><strong>{formatDate(device.last_location_at)}</strong></div>
            {latest && <div className="activity-preview"><span>Latest shared app event</span><strong>{latest.app_label || latest.package_name}</strong><small>{latest.event_type === "foreground" ? "Opened" : "Left app"} · {durationSince(latest.event_at)}</small></div>}
            <details className="device-details">
              <summary>View device details</summary>
              <div className="device-details-grid">
                <div><span>Connection</span><strong>{device.connectivity_state || "Unknown"}</strong></div>
                <div><span>Location sharing</span><strong>{device.sharing_enabled ? "Enabled by owner" : "Paused by owner"}</strong></div>
                <div><span>Location permission</span><strong>{device.location_permission || "Unknown"}</strong></div>
                <div><span>GPS services</span><strong>{device.location_services_enabled == null ? "Unknown" : device.location_services_enabled ? "Enabled" : "Disabled"}</strong></div>
                <div><span>Battery status</span><strong>{device.battery_percent == null ? "Not reported" : `${device.battery_percent}%${device.battery_charging ? " · Charging" : ""}`}</strong></div>
                <div><span>Safe zones</span><strong>{safeZones.filter((zone) => zone.device_id === device.id && zone.enabled).length} enabled</strong></div>
              </div>
              <div className="device-detail-footnote">Sharing and permissions are controlled by the device owner from their Android app.</div>
            </details>
            <div className="device-management-actions">
              <button type="button" className="text-button" disabled={busy} onClick={() => disconnectDevice(device)}>Disconnect device</button>
              <button type="button" className="text-button danger-text-button" disabled={busy} onClick={() => permanentlyDeleteDevice(device)}>Permanently delete</button>
            </div>
          </article>;
        })}</section>}
      <PageControls page={devicePage} setPage={setDevicePage} total={devices.length} />

      <section id="safe-zones" className="panel safe-zone-panel">
        <p className="eyebrow">SAFE ZONE CONFIGURATION</p>
        <h3>Map-based safe zone</h3>
        <p className="muted small-text">Find a place by name, address or postal code, or tap the map to set its centre. The zone can be applied to all paired devices. Exit and return alerts are checked when the device reports a consented location update.</p>
        {devices.length > 0 && <form className="safe-zone-form" onSubmit={createSafeZone}>
          <label>Zone name<input value={safeZoneName} onChange={(event) => setSafeZoneName(event.target.value)} maxLength={100} placeholder="Home, school, office" required /></label>
          <div className="safe-zone-place-search">
            <label>Find place or postal code<input value={safeZonePlaceQuery} onChange={(event) => setSafeZonePlaceQuery(event.target.value)} maxLength={200} placeholder="e.g. Kaunia Railway Station or 5440" /></label>
            <button type="button" className="secondary-button" disabled={safeZonePlaceBusy || !safeZonePlaceQuery.trim()} onClick={findSafeZonePlace}>{safeZonePlaceBusy ? "Searching…" : "Find place"}</button>
          </div>
          {safeZonePlaceMessage && <p className="muted small-text" role="status">{safeZonePlaceMessage}</p>}
          <label>Apply to<select value={safeZoneDeviceId} onChange={(event) => setSafeZoneDeviceId(event.target.value)}><option value="all">All paired devices</option>{devices.map((device) => <option key={device.id} value={device.id}>{device.device_name}</option>)}</select></label>
          <div className="safe-zone-map-wrap">
            <div className="safe-zone-map-help">Tap the map to choose the safe zone centre. Drag/zoom to find the right place.</div>
            <SafeZoneMap latitude={Number(safeZoneLatitude)} longitude={Number(safeZoneLongitude)} radius={Number(safeZoneRadius)} onPick={(lat, lng) => { setSafeZoneLatitude(lat.toFixed(7)); setSafeZoneLongitude(lng.toFixed(7)); }} />
          </div>
          <div className="safe-zone-coordinate-row">
            <label>Latitude<input type="number" min="-90" max="90" step="any" value={safeZoneLatitude} onChange={(event) => setSafeZoneLatitude(event.target.value)} required /></label>
            <label>Longitude<input type="number" min="-180" max="180" step="any" value={safeZoneLongitude} onChange={(event) => setSafeZoneLongitude(event.target.value)} required /></label>
          </div>
          <label>Radius<select value={safeZoneRadius} onChange={(event) => setSafeZoneRadius(event.target.value)}><option value="500">500 metres</option><option value="1000">1 km</option><option value="2000">2 km</option><option value="3000">3 km</option><option value="5000">5 km</option></select></label>
          <button className="primary-button" disabled={busy}>Save safe zone{safeZoneDeviceId === "all" ? " for all devices" : ""}</button>
        </form>}
        {safeZones.length === 0 ? <p className="muted small-text">No safe zones configured yet.</p> : <div className="event-list">{safeZones.slice(safeZonePage * 5, safeZonePage * 5 + 5).map((zone) => <div className="event-row" key={zone.id}><div><strong>{zone.name}</strong><small>{devices.find((device) => device.id === zone.device_id)?.device_name ?? "Device"} · {zone.center_latitude.toFixed(5)}, {zone.center_longitude.toFixed(5)} · {zone.radius_m} m</small></div><button className="text-button" disabled={busy} onClick={() => deleteSafeZone(zone.id)}>Remove</button></div>)}</div>}
        <PageControls page={safeZonePage} setPage={setSafeZonePage} total={safeZones.length} />
      </section>
      <section id="alerts" className="panel alert-panel">
        <p className="eyebrow">SAFETY ALERTS</p>
        <div className="alert-heading-row"><div><h3>Family alerts</h3><p className="muted small-text">{unreadAlerts} unread alert{unreadAlerts === 1 ? "" : "s"}</p></div><button className="secondary-button compact" onClick={markAllAlertsRead} disabled={busy || unreadAlerts === 0}>Mark all read</button></div>
        <div className="alert-filter-row" role="group" aria-label="Filter alerts">
          {(["all", "unread", "read"] as const).map((filter) => <button key={filter} className={alertFilter === filter ? "alert-filter active" : "alert-filter"} onClick={() => { setAlertFilter(filter); setAlertPage(0); }}>{filter === "all" ? `All (${alerts.length})` : filter === "unread" ? `Unread (${unreadAlerts})` : `Read (${alerts.length - unreadAlerts})`}</button>)}
        </div>
        {filteredAlerts.length === 0 ? <p className="muted small-text">{alerts.length === 0 ? "No safety alerts have been shared yet. SOS alerts appear here when a paired device owner sends one." : "No alerts match this filter."}</p> : (
          <>
          <div className="event-list">
            {filteredAlerts.slice(alertPage * 5, alertPage * 5 + 5).map((alert) => (
              <div className={alert.read_at == null ? "event-row alert-row unread" : "event-row alert-row"} key={alert.id}>
                <div>
                  <strong>{alert.alert_type === "sos" ? "SOS emergency alert" : alert.alert_type.replaceAll("_", " ")}{alert.read_at == null && <span className="unread-dot" aria-label="Unread" />}</strong>
                  <small>{devices.find((device) => device.id === alert.device_id)?.device_name ?? "Family device"} · {alert.message ?? "No additional message"}</small>
                </div>
                <div className="alert-row-actions"><time>{formatDate(alert.created_at)}</time>{alert.read_at == null && <button className="text-button" onClick={() => markAlertRead(alert.id)}>Mark read</button>}</div>
              </div>
            ))}
          </div>
          <PageControls page={alertPage} setPage={setAlertPage} total={filteredAlerts.length} />
          </>
        )}
      </section>

      <section id="activity" className="lower-grid">
        <article className="panel analytics-panel">
          <p className="eyebrow">WEEKLY ACTIVITY</p><h3>Daily screen time</h3>
          <p className="muted small-text">Estimated from recorded screen-on/off sessions in the latest seven days.</p>
          <div className="weekly-bars">{dailyScreenTime.map((day) => <div className="weekly-bar" key={day.key}><strong>{day.totalMs ? formatDuration(day.totalMs) : "0m"}</strong><div className="bar-track"><span style={{ height: Math.max(3, day.totalMs / maxDailyScreenMs * 100) + "%" }} /></div><small>{day.label}</small></div>)}</div>
        </article>
        <article className="panel analytics-panel">
          <p className="eyebrow">APP USAGE CHART</p><h3>Most-used apps</h3>
          <p className="muted small-text">Estimated foreground time from consented app activity events.</p>
          {usageSummary.length === 0 ? <p className="muted small-text">No complete app sessions yet.</p> : <div className="app-usage-bars">{usageSummary.slice(0, 6).map((item) => <div className="app-usage-row" key={item.deviceId + ":" + item.packageName}><div><strong>{item.appLabel}</strong><small>{formatDuration(item.totalMs)}</small></div><div className="bar-track"><span style={{ width: Math.max(2, item.totalMs / maxAppUsageMs * 100) + "%" }} /></div></div>)}</div>}
        </article>
        <article className="panel analytics-panel">
          <p className="eyebrow">BATTERY HISTORY</p><h3>Recent battery levels</h3>
          <p className="muted small-text">Recorded during successful device-status syncs.</p>
          {batteryHistory.length === 0 ? <p className="muted small-text">No battery history yet. Device Status consent and a successful sync are required.</p> : <div className="event-list">{batteryHistory.slice(0, 8).map((point) => <div className="event-row" key={point.id}><div><strong>{devices.find((device) => device.id === point.device_id)?.device_name ?? "Device"}</strong><small>{formatDate(point.recorded_at)} · {point.charging ? "Charging" : "Not charging"}</small></div><time>{point.battery_percent}%</time></div>)}</div>}
        </article>
        <article className="panel screen-sessions-panel">
          <p className="eyebrow">SCREEN TIME</p><h3>Screen-on sessions</h3>
          <p className="muted small-text">Each session is calculated from recorded screen-on and screen-off timestamps. An active session grows as new dashboard data arrives.</p>
          {screenSessions.length === 0 ? <p className="muted small-text">No screen sessions yet. The device owner must enable Screen Events consent and Android Usage Access.</p> : <div className="event-list">{screenSessions.slice(screenPage * 5, screenPage * 5 + 5).map((session, index) => <div className="event-row" key={session.deviceId + ":" + session.startedAt + ":" + index}><div><strong>{devices.find((device) => device.id === session.deviceId)?.device_name ?? "Device"}</strong><small>{session.endedAt ? "Screen on " + formatDate(session.startedAt) + " · off " + formatDate(session.endedAt) : "Screen still reported on · started " + formatDate(session.startedAt)}</small></div><time className={session.endedAt ? "" : "session-active"}>{formatDuration(session.durationMs)}{session.endedAt ? "" : " · active"}</time></div>)}</div>}
          <PageControls page={screenPage} setPage={setScreenPage} total={screenSessions.length} />
          <details className="screen-event-details"><summary>Show raw screen on/off history</summary>
            {screenEvents.length === 0 ? <p className="muted small-text">No events recorded.</p> : <div className="event-list">{screenEvents.slice(0, 20).map((event) => <div className="event-row" key={event.id}><div><strong>{devices.find((device) => device.id === event.device_id)?.device_name ?? "Device"}</strong><small>{event.event_type === "screen_on" ? "Screen turned on" : "Screen turned off"}</small></div><time>{formatDate(event.event_at)}</time></div>)}</div>}
          </details>
        </article>
        <article className="panel"><p className="eyebrow">APP TIME ESTIMATE</p><h3>Observed foreground time</h3><p className="muted small-text">Estimated from the consented foreground/background events currently synced to the dashboard. It may be incomplete if a sync or app transition was missed.</p>{usageSummary.length === 0 ? <p className="muted small-text">No complete app sessions are available yet.</p> : <div className="event-list">{usageSummary.slice(summaryPage * 5, summaryPage * 5 + 5).map((item) => <div className="event-row" key={`${item.deviceId}:${item.packageName}`}><div><strong>{item.appLabel}</strong><small>{devices.find((device) => device.id === item.deviceId)?.device_name ?? "Device"}</small></div><time>{formatDuration(item.totalMs)}</time></div>)}</div>}<PageControls page={summaryPage} setPage={setSummaryPage} total={usageSummary.length} /></article>
        <article className="panel"><p className="eyebrow">APP ACTIVITY</p><h3>Shared app usage</h3>{events.length === 0 ? <p className="muted small-text">No app-usage events have been shared yet. App usage remains optional and requires the device owner to enable Usage Access.</p> : <div className="event-list">{events.slice(usagePage * 5, usagePage * 5 + 5).map((event) => <div className="event-row" key={event.id}><div><strong>{event.app_label || event.package_name}</strong><small>{event.event_type === "foreground" ? "App opened" : "App left foreground"}</small></div><time>{formatDate(event.event_at)}</time></div>)}</div>}<PageControls page={usagePage} setPage={setUsagePage} total={events.length} /></article>
      </section>
    </>}
    <footer className="footer-note">FamilyTrack · Family device management</footer>
  </main>;
}