package app.roadtrip.engine

/** A planned trip: a route plus its per-state breakdown. Build with [TripFactory]. */
class Trip(
    val id: String,
    val originName: String,
    val destinationName: String,
    val route: Route,
    val states: List<StateSegment>,
) {
    val totalM: Double get() = route.totalM
    val plannedDurationS: Double get() = route.plannedTotalS
}

object TripFactory {
    fun create(
        id: String,
        originName: String,
        destinationName: String,
        route: Route,
        lookup: StateLookup = PolygonStateLookup.bundled(),
    ): Trip = Trip(id, originName, destinationName, route, StateSegmenter.segment(route, lookup))

    fun fromRouteData(
        id: String,
        originName: String,
        destinationName: String,
        data: RouteData,
        lookup: StateLookup = PolygonStateLookup.bundled(),
    ): Trip = create(id, originName, destinationName, data.toRoute(), lookup)
}
