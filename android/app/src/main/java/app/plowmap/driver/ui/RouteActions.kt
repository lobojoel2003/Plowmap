package app.plowmap.driver.ui

/** Callbacks of the route screen. */
interface RouteActions {
    fun toggleBlade()
    fun previousInstruction()
    fun nextInstruction()
    fun recenter()
    fun onMapGesture()
    fun toggleVoice()
    fun downloadOfflineMap()
    fun loadRoute()
    fun signOut()
    fun startTracking()
    fun onLocationPermissionDenied()
}
