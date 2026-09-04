# Dependency and map-provider policy

## Frontend dependency gate

- `package.json` uses exact versions.
- `package-lock.json` is mandatory and every package entry must contain a trusted npm registry URL plus SHA-512 integrity.
- CI runs `npm run verify:lockfile` before `npm ci`, does not restore an npm cache before that check, and refuses incomplete or silently regenerated lockfiles.
- React-Leaflet and dependencies with field-of-use or ethical-use restrictions require explicit legal approval and are currently forbidden.
- The CI release produces CycloneDX SBOMs and scans source, manifests and exact release images.

## Map provider

The browser receives the tile URL and attribution at build time:

- `VITE_TILE_URL`
- `VITE_TILE_ATTRIBUTION`
- `SNOWOPS_TILE_CSP_SOURCE`

The URL origin and CSP source must match. The default is `https://tile.openstreetmap.org/{z}/{x}/{y}.png`, without rotating subdomains. The UI must preserve visible attribution and the HTTP edge must use `strict-origin-when-cross-origin`, allowing the tile provider to receive the site origin. Production operators must select a provider whose capacity and terms fit their expected traffic; public OSM tiles are not an SLA-backed commercial service.

## Session modes

`REAL` and `TEST` are explicit database values. The free-text reason never controls simulation access, reporting labels or pilot analytics. Mode may be changed only while the session remains `PLANNED`.
