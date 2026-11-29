/**
 * How boundaries are drawn on the base map.
 *
 * The base map (OpenFreeMap / OpenMapTiles, built from OpenStreetMap) draws agreed borders and dashed de-facto
 * lines for disputed areas. That does not show India's official boundary, and OpenStreetMap's data cannot draw it
 * reliably either: tried on 29 Nov 2026 (decision D-020), showing "lines claimed by India" left most of the
 * northern boundary (Kashmir, Arunachal Pradesh) missing.
 *
 * So by default ('none') no boundary lines are drawn at all (international, disputed or state); names,
 * coastlines and cities remain. An official boundary needs an authoritative source (for example Survey of
 * India data or an Indian map provider) and legal review before any public release (HLD section 5).
 *
 * VITE_BOUNDARY_VIEW=default at build time restores the base map's own rendering (development only).
 */
export const BOUNDARY_VIEW = import.meta.env?.VITE_BOUNDARY_VIEW === 'default' ? 'default' : 'none'

export function applyBoundaryView(map, view = BOUNDARY_VIEW) {
  if (view === 'default') return
  for (const layer of map.getStyle().layers) {
    if (layer['source-layer'] === 'boundary') {
      map.setLayoutProperty(layer.id, 'visibility', 'none')
    }
  }
}
