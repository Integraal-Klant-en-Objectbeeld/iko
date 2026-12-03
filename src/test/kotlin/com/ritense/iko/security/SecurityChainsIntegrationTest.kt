/*
 * Copyright 2026 Den Haag, Ritense, Rotterdam, Utrecht, the Netherlands.
 *
 * Licensed under EUPL, Version 1.2 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.ritense.iko.security

import com.ritense.iko.BaseIntegrationTest
import com.ritense.iko.IkoTestConfiguration
import com.ritense.iko.TestIkoApplication
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.reset
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalManagementPort
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.ApplicationContext
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.filter.ForwardedHeaderFilter
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/**
 * Records how the security filter chains behave today, so that a Spring
 * Security upgrade that changes any of it fails loudly.
 *
 * Runs on a random port (instead of [BaseIntegrationTest]'s mock environment)
 * because the actuator lives on a separate management port, which only starts
 * alongside a real web server. The production JWT mapping is restored via
 * [TestPropertySource], overriding the `mock` prefix/claim from
 * `application-test.yml`. Prometheus export is re-enabled because
 * `@SpringBootTest` disables metrics export by default, which would otherwise
 * hide the `/actuator/prometheus` endpoint that production exposes.
 */
@SpringBootTest(
    classes = [
        TestIkoApplication::class,
        IkoTestConfiguration::class,
    ],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
)
@TestPropertySource(
    properties = [
        "spring.security.oauth2.resourceserver.jwt.authority-prefix=",
        "spring.security.oauth2.resourceserver.jwt.authorities-claim-name=[resource_access][iko][roles]",
        "management.prometheus.metrics.export.enabled=true",
    ],
)
@AutoConfigureMockMvc
internal class SecurityChainsIntegrationTest : BaseIntegrationTest() {

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var jwtDecoder: JwtDecoder

    @Autowired
    private lateinit var context: ApplicationContext

    @LocalManagementPort
    private var managementPort: Int = 0

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    @BeforeEach
    fun resetJwtDecoder() {
        reset(jwtDecoder)
    }

    @Test
    fun `API request without token is rejected with 401`() {
        mockMvc.perform(get("/aggregated-data-profiles/pets?id=externalId"))
            .andExpect(status().isUnauthorized)
    }

    @Test
    fun `API request with a bearer JWT carrying the profile role is served`() {
        whenever(jwtDecoder.decode(TOKEN)).thenReturn(
            Jwt.withTokenValue(TOKEN)
                .header("alg", "none")
                .subject("api-client")
                .claim("resource_access", mapOf("iko" to mapOf("roles" to listOf("ROLE_ADMIN"))))
                .build(),
        )

        val mvcResult = mockMvc.perform(
            get("/aggregated-data-profiles/pets?id=externalId").header("Authorization", "Bearer $TOKEN"),
        )
            .andExpect(request().asyncStarted())
            .andReturn()

        mockMvc.perform(asyncDispatch(mvcResult))
            .andExpect(status().isOk)
    }

    @Test
    fun `admin mutating request without CSRF token is rejected with 403`() {
        mockMvc.perform(
            delete("/admin/aggregated-data-profiles/$PETS_PROFILE_ID/cache")
                .with(oidcLogin().authorities(SimpleGrantedAuthority("ROLE_ADMIN"))),
        )
            .andExpect(status().isForbidden)
    }

    @Test
    fun `admin mutating request with CSRF header is accepted`() {
        mockMvc.perform(
            delete("/admin/aggregated-data-profiles/$PETS_PROFILE_ID/cache")
                .with(oidcLogin().authorities(SimpleGrantedAuthority("ROLE_ADMIN")))
                .with(csrf().asHeader()),
        )
            .andExpect(status().isOk)
    }

    @Test
    fun `actuator health is publicly readable on the management port`() {
        val response = getFromManagementPort("/actuator/health")

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.body()).contains("\"status\":\"UP\"")
        // show-details: always -> component details are visible without authentication
        assertThat(response.body()).contains("\"components\"")
    }

    @Test
    fun `actuator prometheus is publicly readable on the management port`() {
        val response = getFromManagementPort("/actuator/prometheus")

        assertThat(response.statusCode()).isEqualTo(200)
    }

    @Test
    fun `actuator endpoints outside the exposure list are not served`() {
        val response = getFromManagementPort("/actuator/env")

        assertThat(response.statusCode()).isEqualTo(404)
    }

    @Test
    fun `forwarded headers are handled by the framework filter`() {
        val filters = context.getBeansOfType(FilterRegistrationBean::class.java).values.map { it.filter }

        assertThat(filters).anyMatch { it is ForwardedHeaderFilter }
    }

    private fun getFromManagementPort(path: String): HttpResponse<String> = httpClient.send(
        HttpRequest.newBuilder(URI.create("http://localhost:$managementPort$path")).GET().build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private companion object {
        const val TOKEN = "t"
        const val PETS_PROFILE_ID = "6d8f1b3c-5a7e-4c2d-9b1f-0a2c4e6f8d1b"
    }
}