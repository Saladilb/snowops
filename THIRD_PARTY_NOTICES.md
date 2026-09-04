# Third-party notices

SnowOps includes or builds with the following direct frontend dependencies. The authoritative dependency inventory and transitive licenses are produced by the CI CycloneDX SBOM.

| Component | Version | License | Purpose |
|---|---:|---|---|
| Leaflet | 1.9.4 | BSD-2-Clause | Interactive road map |
| React | 18.2.0 | MIT | User interface |
| React DOM | 18.2.0 | MIT | Browser rendering |
| React Router DOM | 6.30.2 | MIT | Client-side routing |
| TypeScript | 5.9.3 | Apache-2.0 | Type checking and compilation |
| Vite | 5.4.21 | MIT | Frontend build tooling |

Map tiles are not bundled with SnowOps. The default configuration uses the OpenStreetMap Foundation public tile service and must retain the visible `<a href="https://www.openstreetmap.org/copyright">© OpenStreetMap contributors</a>` attribution. Operators may configure another provider and are responsible for its terms, attribution, capacity, and privacy requirements.

React-Leaflet and `@react-leaflet/core` are not used by SnowOps v27 or later.
