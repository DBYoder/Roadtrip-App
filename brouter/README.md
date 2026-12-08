# brouter (vendored)

Runtime of [BRouter](https://github.com/abrensch/brouter) (MIT, see `LICENSE`), used for fully
offline routing on the head unit. Upstream commit `506b699b74383d1bf5a070bf445d4c8d520f1912`.

The five upstream runtime modules are merged into one source tree, **unchanged**:

| upstream module        | packages              |
|------------------------|-----------------------|
| `brouter-util`         | `btools.util`         |
| `brouter-codec`        | `btools.codec`        |
| `brouter-expressions`  | `btools.expressions`  |
| `brouter-mapaccess`    | `btools.mapaccess`    |
| `brouter-core`         | `btools.router`       |

No dependencies, no Android or JVM-specific APIs beyond Java 11. Not copied: the map creator
(only needed to build `.rd5` data), the server, the Android app.

To update: re-copy `src/main/java` of those five modules and bump the commit above.
