# offline

`OfflineRouter`: car routing with no network, using the vendored BRouter (`:brouter`) and `.rd5` tiles.

- `installProfile(dir)` copies the bundled profiles (`car-fast`, the default: least travel time with US speeds; `car-vario`: BRouter's kinematic eco/time blend) + `lookups.dat` out of the jar (BRouter reads files).
- `route(start, end, via)` returns an engine `RouteData` with BRouter's per-point kinematic times, ready for `toRoute()`.
- `missingTiles(points)` / `tilesFor(points)` name the 5x5-degree tiles a trip needs (e.g. `W80_N35.rd5`).

Tests route over a 10 KB real rd5 built from BRouter's own Dreieich test extract (`src/test/resources/segments`).
Real trip tiles come from `https://brouter.de/brouter/segments4/` (about 20-100+ MB each; not checked in).
Tile data must match the bundled `lookups.dat` version (BRouter rejects a mismatch).
