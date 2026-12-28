package org.pocketnutrition.api.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.http.HttpClient
import java.time.Duration

@Configuration
class VaultClientConfig {

    /** Never follows a redirect: the token must not leave for a host the operator does not trust. */
    @Bean
    fun vaultRestClient(): RestClient {
        val http = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build()
        val factory = JdkClientHttpRequestFactory(http).apply { setReadTimeout(TIMEOUT) }
        return RestClient.builder().requestFactory(factory).build()
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(5)
    }
}
