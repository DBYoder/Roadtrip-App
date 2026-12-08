package app.roadtrip.grid.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import app.roadtrip.grid.TripRepository

/**
 * Android Auto entry point. Declared in the manifest as a NAVIGATION-category app: that category is the one that may
 * draw freely on a Surface, which is how we get the Neon Grid look (no map is required).
 */
class TripCarAppService : CarAppService() {
    // Sideload/personal build: accept any host. A published build would pin Google's signing certificates.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen {
            TripRepository.ensureLoaded(carContext)
            return TripScreen(carContext)
        }
    }
}
