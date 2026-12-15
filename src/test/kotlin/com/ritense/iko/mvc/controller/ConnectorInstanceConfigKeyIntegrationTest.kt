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

package com.ritense.iko.mvc.controller

import com.ritense.iko.BaseIntegrationTest
import com.ritense.iko.connectors.domain.Connector
import com.ritense.iko.connectors.domain.ConnectorInstance
import com.ritense.iko.connectors.repository.ConnectorInstanceRepository
import com.ritense.iko.connectors.repository.ConnectorRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.FieldSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.util.HtmlUtils
import java.net.URI
import java.util.UUID

/**
 * Regression test for support ticket 40066: config keys that are not a plain path segment (for example a URL such as
 * `https://example.com`) could not be viewed or deleted in the admin UI, because the key was put raw into the URL path.
 *
 * Requests go through MockMvc with the real Spring Security filter chain, so they also pass the default
 * `StrictHttpFirewall` that rejected the old URLs.
 */
@AutoConfigureMockMvc
internal class ConnectorInstanceConfigKeyIntegrationTest : BaseIntegrationTest() {

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var connectorRepository: ConnectorRepository

    @Autowired
    private lateinit var connectorInstanceRepository: ConnectorInstanceRepository

    private lateinit var connector: Connector
    private lateinit var instance: ConnectorInstance

    @BeforeEach
    fun createConnectorInstance() {
        val suffix = UUID.randomUUID().toString().take(8)
        connector = connectorRepository.save(
            Connector(
                id = UUID.randomUUID(),
                name = "Config key test $suffix",
                tag = "config-key-test-$suffix",
                connectorCode = "# test yaml",
            ),
        )
        instance = connectorInstanceRepository.save(
            ConnectorInstance(
                id = UUID.randomUUID(),
                name = "Config key test instance $suffix",
                connector = connector,
                tag = "config-key-test-instance-$suffix",
                config = KEYS.associateWith { valueOf(it) },
            ),
        )
    }

    @AfterEach
    fun deleteConnectorInstance() {
        connectorInstanceRepository.deleteById(instance.id)
        connectorRepository.deleteById(connector.id)
    }

    @ParameterizedTest
    @FieldSource("KEYS")
    fun `config value can be viewed for key`(key: String) {
        val body = mockMvc.perform(
            get("$instancePath/config/value")
                .param("key", key)
                .header("HX-Request", "true")
                .with(admin()),
        )
            .andExpect(status().isOk)
            .andReturn().response.contentAsString

        assertThat(renderedValue(body)).isEqualTo(valueOf(key))
    }

    @ParameterizedTest
    @FieldSource("KEYS")
    fun `config pair can be deleted for key`(key: String) {
        mockMvc.perform(
            delete("$instancePath/config")
                .param("key", key)
                .header("HX-Request", "true")
                .with(admin())
                .with(csrf().asHeader()),
        )
            .andExpect(status().isOk)

        assertThat(storedConfig()).doesNotContainKey(key).hasSize(KEYS.size - 1)
    }

    @Test
    fun `view and delete URLs rendered on the instance page reach the right config pair`() {
        val page = mockMvc.perform(get(instancePath).header("HX-Request", "true").with(admin()))
            .andExpect(status().isOk)
            .andReturn().response.contentAsString

        val viewUrls = renderedUrls(page, "hx-get", "/config/value?")
        val deleteUrls = renderedUrls(page, "hx-delete", "/config?")
        assertThat(viewUrls).hasSize(KEYS.size)
        assertThat(deleteUrls).hasSize(KEYS.size)

        val viewedValues = viewUrls.map { url ->
            val body = mockMvc.perform(get(URI.create(url)).header("HX-Request", "true").with(admin()))
                .andExpect(status().isOk)
                .andReturn().response.contentAsString
            renderedValue(body)
        }
        assertThat(viewedValues).containsExactlyInAnyOrderElementsOf(KEYS.map(::valueOf))

        deleteUrls.forEachIndexed { index, url ->
            mockMvc.perform(
                delete(URI.create(url)).header("HX-Request", "true").with(admin()).with(csrf().asHeader()),
            )
                .andExpect(status().isOk)
            assertThat(storedConfig()).hasSize(KEYS.size - index - 1)
        }
    }

    private val instancePath: String
        get() = "/admin/connectors/${connector.id}/instances/${instance.id}"

    private fun admin(): RequestPostProcessor = oidcLogin().authorities(SimpleGrantedAuthority("ROLE_ADMIN"))

    private fun storedConfig(): Map<String, String> = connectorInstanceRepository.findById(instance.id).orElseThrow().config

    private fun renderedValue(body: String): String? = VALUE_DIV.find(body)?.groupValues?.get(1)?.let(HtmlUtils::htmlUnescape)

    private fun renderedUrls(page: String, attribute: String, marker: String): List<String> = Regex("""\s$attribute="([^"]*)"""")
        .findAll(page)
        .map { HtmlUtils.htmlUnescape(it.groupValues[1]) }
        .filter { it.contains(marker) }
        .toList()

    companion object {
        @JvmField
        val KEYS = listOf(
            "plain",
            "a.b",
            "a:b",
            "a\"b",
            "https://example.com",
            "a/b",
            "a%b",
            "a?b",
            "a#b",
        )

        private val VALUE_DIV = Regex("""<div>([^<]*)</div>""")

        private fun valueOf(key: String) = "value of $key"
    }
}