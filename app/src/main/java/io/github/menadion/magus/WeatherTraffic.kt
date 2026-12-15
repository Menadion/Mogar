package io.github.menadion.magus

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException

// What the weather's loading bar runs on (M, 2026-12-15: "why not incorporate a loading bar so its
// not mistaken for a hanging app?"). MapLibre says nothing about one layer's progress, so the count
// comes from the download client WeatherColours hands it: every request to a weather server that
// has started and not yet finished. It covers switching on, panning to new tiles and the hourly
// refresh alike, which is what lets the bar replace the ten-second cap on the old dim.
object WeatherTraffic {
    // RainViewer (radar), NASA GIBS (Himawari) and EUMETSAT (Meteosat and its rain).
    private val HOSTS = setOf("tilecache.rainviewer.com", "gibs.earthdata.nasa.gov", "view.eumetsat.int")

    // How a request ended. ANSWERED is any reply short of a server error, a "no tile here" included:
    // the server is there. CANCELLED is MapLibre dropping a tile it no longer needs (a pan away),
    // which is not a failure.
    enum class Outcome { ANSWERED, FAILED, CANCELLED }

    private val _inFlight = MutableStateFlow(0)
    val inFlight: StateFlow<Int> = _inFlight.asStateFlow()

    // Goes up by one when a batch (from the first request starting to the last one ending) ends with
    // every tile failed, cancelled ones aside. Once only, until a tile gets through again, so a phone
    // that is offline hears "Couldn't load the weather" once, not on every pan.
    private val _allFailed = MutableStateFlow(0)
    val allFailed: StateFlow<Int> = _allFailed.asStateFlow()

    private val lock = Any()
    private var answered = 0
    private var failed = 0
    private var warned = false

    fun count(chain: Interceptor.Chain, next: () -> Response): Response {
        if (chain.request().url.host !in HOSTS) return next()
        started()
        var outcome = Outcome.FAILED
        try {
            val response = next()
            // Read here, so the count covers the tile coming down and not only the reply's first
            // line. Weather tiles are tens of kilobytes; EUMETSAT's are already read by then.
            val body = response.body
            val bytes = body?.bytes()
            outcome = if (response.code < 500) Outcome.ANSWERED else Outcome.FAILED
            return if (bytes == null) response
            else response.newBuilder().body(bytes.toResponseBody(body.contentType())).build()
        } catch (e: IOException) {
            if (chain.call().isCanceled()) outcome = Outcome.CANCELLED
            throw e
        } finally {
            finished(outcome)
        }
    }

    fun started() = synchronized(lock) {
        if (_inFlight.value == 0) {
            answered = 0
            failed = 0
        }
        _inFlight.value += 1
    }

    fun finished(outcome: Outcome) = synchronized(lock) {
        when (outcome) {
            Outcome.ANSWERED -> answered++
            Outcome.FAILED -> failed++
            Outcome.CANCELLED -> Unit
        }
        _inFlight.value -= 1
        if (_inFlight.value == 0) {
            if (answered > 0) warned = false
            else if (failed > 0 && !warned) {
                warned = true
                _allFailed.value += 1
            }
        }
    }
}
