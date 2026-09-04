import { useEffect, useMemo, useRef } from 'react'
import L, { type LatLngExpression, type LayerGroup, type Map as LeafletMap } from 'leaflet'
import type { Coordinate, EvidenceMedia, GpsPoint, RoadSegment } from '../types'
import { statusLabel } from '../format'

type MapMode = 'priority' | 'coverage' | 'public'

interface Props {
  roads: RoadSegment[]
  track?: GpsPoint[]
  center: [number, number]
  zoom?: number
  mode?: MapMode
  height?: number | string
  draft?: Coordinate[]
  onMapClick?: (coordinate: Coordinate) => void
  onRoadClick?: (road: RoadSegment) => void
  selectedRoadId?: string
  evidence?: EvidenceMedia[]
}

const DEFAULT_TILE_URL = 'https://tile.openstreetmap.org/{z}/{x}/{y}.png'
const DEFAULT_ATTRIBUTION = '<a href="https://www.openstreetmap.org/copyright">© OpenStreetMap contributors</a>'

const priorityColors: Record<string, string> = {
  CRITICAL: '#e45a35', MAIN: '#163f35', RESIDENTIAL: '#3c8b73', SECONDARY: '#7c9d91',
  ON_DEMAND: '#d89d45', DO_NOT_CLEAN: '#aeb9b5', UNKNOWN: '#aeb9b5',
}

const statusColors: Record<string, string> = {
  COVERED: '#2b8a68', LIKELY_CLEANED: '#2b8a68', IN_PROGRESS: '#e4a11b',
  PARTIALLY_COVERED: '#d89d45', DISPUTED: '#dc7a38', NOT_COVERED: '#b7c0bc',
  NOT_CLEANED: '#b7c0bc', PLANNED: '#6f8f84', UNREACHABLE: '#bd4d4d', BLOCKED: '#bd4d4d',
  IGNORED: '#d8dedb', NOT_IN_SCOPE: '#d8dedb', DELAYED: '#8e75a8',
}

function escapeHtml(value: string): string {
  return value.replace(/[&<>'"]/g, char => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' }[char] || char))
}

function tileConfig() {
  const url = import.meta.env.VITE_TILE_URL?.trim() || DEFAULT_TILE_URL
  const attribution = import.meta.env.VITE_TILE_ATTRIBUTION?.trim() || DEFAULT_ATTRIBUTION
  return { url, attribution }
}

export function MapView({ roads, track = [], center, zoom = 15, mode = 'priority', height = 480, draft = [], onMapClick, onRoadClick, selectedRoadId, evidence = [] }: Props) {
  const containerRef = useRef<HTMLDivElement | null>(null)
  const mapRef = useRef<LeafletMap | null>(null)
  const dataLayersRef = useRef<LayerGroup | null>(null)
  const onMapClickRef = useRef(onMapClick)
  const onRoadClickRef = useRef(onRoadClick)

  onMapClickRef.current = onMapClick
  onRoadClickRef.current = onRoadClick

  const allPositions = useMemo<LatLngExpression[]>(() => [
    ...roads.flatMap(road => road.coordinates.map(point => [point.lat, point.lon] as LatLngExpression)),
    ...track.map(point => [point.lat, point.lon] as LatLngExpression),
    ...evidence.filter(item => item.lat != null && item.lon != null).map(item => [item.lat!, item.lon!] as LatLngExpression),
    ...draft.map(point => [point.lat, point.lon] as LatLngExpression),
  ], [roads, track, evidence, draft])

  useEffect(() => {
    const container = containerRef.current
    if (!container) return

    const map = L.map(container, { scrollWheelZoom: true }).setView(center, zoom)
    const dataLayers = L.layerGroup().addTo(map)
    const { url, attribution } = tileConfig()
    L.tileLayer(url, { attribution, maxZoom: 19, crossOrigin: true }).addTo(map)
    map.on('click', event => onMapClickRef.current?.({ lat: event.latlng.lat, lon: event.latlng.lng }))

    mapRef.current = map
    dataLayersRef.current = dataLayers

    const resize = () => map.invalidateSize({ pan: false })
    const frame = window.requestAnimationFrame(resize)
    const timer = window.setTimeout(resize, 100)
    const observer = new ResizeObserver(resize)
    observer.observe(container)

    return () => {
      window.cancelAnimationFrame(frame)
      window.clearTimeout(timer)
      observer.disconnect()
      map.remove()
      dataLayersRef.current = null
      mapRef.current = null
    }
    // The map instance and tile provider are intentionally created once per mounted component.
    // Dynamic roads, GPS and callbacks are updated through refs and the layer group below.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useEffect(() => {
    const map = mapRef.current
    const dataLayers = dataLayersRef.current
    if (!map || !dataLayers) return

    dataLayers.clearLayers()
    const roadColor = (road: RoadSegment) => {
      if (mode === 'priority') return priorityColors[road.priority] || priorityColors.UNKNOWN
      return statusColors[road.publicStatus || ''] || statusColors[(road as RoadSegment & { status?: string }).status || ''] || priorityColors[road.priority]
    }

    roads.forEach(road => {
      const line = L.polyline(road.coordinates.map(point => [point.lat, point.lon] as [number, number]), {
        color: selectedRoadId === road.id ? '#e4a11b' : roadColor(road),
        weight: selectedRoadId === road.id ? 10 : mode === 'priority' && road.priority === 'CRITICAL' ? 8 : 6,
        opacity: road.winterActive ? .92 : .45,
        bubblingMouseEvents: false,
      }).addTo(dataLayers)
      const label = statusLabel[road.publicStatus || road.priority] || road.priority
      const coverage = road.coveragePercent == null ? '' : `<br>Покрытие: ${Math.round(road.coveragePercent)}%`
      line.bindTooltip(`<b>${escapeHtml(road.name)}</b><br>${escapeHtml(label)}${coverage}`, { sticky: true })
      line.on('click', () => onRoadClickRef.current?.(road))
    })

    if (track.length > 1) {
      L.polyline(track.map(point => [point.lat, point.lon] as [number, number]), {
        color: '#102b25', weight: 3, dashArray: '7 7', opacity: .9,
      }).addTo(dataLayers)
    }
    if (track.length > 0) {
      const last = track[track.length - 1]
      L.circleMarker([last.lat, last.lon], {
        radius: 8, color: '#fff', weight: 3, fillColor: '#e4a11b', fillOpacity: 1,
      }).bindTooltip('Последняя GPS-точка').addTo(dataLayers)
    }

    evidence.filter(item => item.lat != null && item.lon != null).forEach(item => {
      const fillColor = item.status === 'APPROVED' ? '#2b8a68' : item.status === 'REJECTED' ? '#bd4d4d' : '#e4a11b'
      const label = item.mediaType === 'VIDEO' ? 'Видеоклип' : 'Автокадр'
      L.circleMarker([item.lat!, item.lon!], {
        radius: item.mediaType === 'VIDEO' ? 7 : 6, color: '#fff', weight: 2, fillColor, fillOpacity: 1,
      }).bindTooltip(`<b>${label}</b><br>${escapeHtml(item.roadSegmentName || 'Без привязки к дороге')}`).addTo(dataLayers)
    })

    if (draft.length > 0) {
      L.polyline(draft.map(point => [point.lat, point.lon] as [number, number]), {
        color: '#e4a11b', weight: 5, dashArray: '8 6',
      }).addTo(dataLayers)
      draft.forEach(point => L.circleMarker([point.lat, point.lon], {
        radius: 5, color: '#e4a11b', fillColor: '#e4a11b', fillOpacity: 1,
      }).addTo(dataLayers))
    }

    map.invalidateSize({ pan: false })
    if (allPositions.length >= 2) {
      const bounds = L.latLngBounds(allPositions)
      if (bounds.isValid()) map.fitBounds(bounds, { padding: [28, 28], maxZoom: 17 })
    } else {
      map.setView(center, zoom)
    }
  }, [roads, track, center, zoom, mode, draft, selectedRoadId, evidence, allPositions])

  return <div className="map-frame" style={{ height }}>
    <div ref={containerRef} className="leaflet-map" role="application" aria-label="Карта дорог и маршрута" />
  </div>
}
