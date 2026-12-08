package dev.gsm.core.net

import java.net.http.HttpClient
import java.time.Duration

private val DEFAULT_CONNECT_TIMEOUT: Duration = Duration.ofSeconds(10)

internal fun newHttpClient(
    connectTimeout: Duration = DEFAULT_CONNECT_TIMEOUT,
    redirects: HttpClient.Redirect = HttpClient.Redirect.NEVER,
): HttpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).followRedirects(redirects).build()
