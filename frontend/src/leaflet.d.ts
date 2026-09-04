declare module 'leaflet' {
  export type LatLngExpression = [number, number] | { lat: number; lng: number }
  export interface LatLngBounds { isValid(): boolean }
  export interface MapEvent { latlng: { lat: number; lng: number } }
  export interface LayerContainer {}
  export interface Map extends LayerContainer {
    setView(center: LatLngExpression, zoom: number): Map
    on(event: 'click', handler: (event: MapEvent) => void): Map
    invalidateSize(options?: { pan?: boolean }): Map
    fitBounds(bounds: LatLngBounds, options?: { padding?: [number, number]; maxZoom?: number }): Map
    remove(): void
  }
  export interface LayerGroup extends LayerContainer {
    addTo(map: Map): LayerGroup
    clearLayers(): LayerGroup
  }
  export interface Layer {
    addTo(target: LayerContainer): this
    bindTooltip(content: string, options?: { sticky?: boolean }): this
    on(event: 'click', handler: () => void): this
  }
  export interface LeafletStatic {
    map(element: HTMLElement, options?: { scrollWheelZoom?: boolean }): Map
    layerGroup(): LayerGroup
    tileLayer(url: string, options?: { attribution?: string; maxZoom?: number; crossOrigin?: boolean }): Layer
    polyline(positions: LatLngExpression[], options?: Record<string, unknown>): Layer
    circleMarker(position: LatLngExpression, options?: Record<string, unknown>): Layer
    latLngBounds(positions: LatLngExpression[]): LatLngBounds
  }
  const leaflet: LeafletStatic
  export default leaflet
}
