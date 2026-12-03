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

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.oauth2.jwt.Jwt

/**
 * Pins the production JWT-to-authority mapping (`application.yml`: empty prefix,
 * claim `[resource_access][iko][roles]`) so a Spring Security upgrade cannot
 * silently change which authorities an API caller gets.
 */
internal class JwtAuthenticationConverterTest {
    private val converter = SecurityConfig().jwtAuthenticationConverter("", "[resource_access][iko][roles]")

    @Test
    fun `maps resource_access iko roles to authorities without prefix`() {
        val jwt = jwt(mapOf("resource_access" to mapOf("iko" to mapOf("roles" to listOf("ROLE_X", "ROLE_Y")))))

        val authentication = converter.convert(jwt)

        assertThat(roles(authentication!!))
            .containsExactlyInAnyOrder("ROLE_X", "ROLE_Y")
        assertThat(authentication.name).isEqualTo("user")
    }

    @Test
    fun `ignores roles of other clients and realm roles`() {
        val jwt = jwt(
            mapOf(
                "resource_access" to mapOf(
                    "iko" to mapOf("roles" to listOf("ROLE_X")),
                    "other-client" to mapOf("roles" to listOf("ROLE_OTHER")),
                ),
                "realm_access" to mapOf("roles" to listOf("ROLE_REALM")),
            ),
        )

        val authentication = converter.convert(jwt)

        assertThat(roles(authentication!!)).containsExactly("ROLE_X")
    }

    @Test
    fun `applies the configured authority prefix`() {
        val prefixed = SecurityConfig().jwtAuthenticationConverter("PREFIX_", "[resource_access][iko][roles]")
        val jwt = jwt(mapOf("resource_access" to mapOf("iko" to mapOf("roles" to listOf("ROLE_X")))))

        val authentication = prefixed.convert(jwt)

        assertThat(roles(authentication!!)).containsExactly("PREFIX_ROLE_X")
    }

    @Test
    fun `adds the Spring Security 7 bearer factor authority`() {
        val jwt = jwt(mapOf("resource_access" to mapOf("iko" to mapOf("roles" to listOf("ROLE_X")))))

        val authentication = converter.convert(jwt)

        assertThat(authentication!!.authorities.map { it.authority }).contains("FACTOR_BEARER")
    }

    /** Role authorities only; Spring Security 7 also adds `FACTOR_*` authentication-factor authorities. */
    private fun roles(authentication: AbstractAuthenticationToken): List<String> = authentication.authorities
        .mapNotNull { it.authority }
        .filterNot { it.startsWith("FACTOR_") }

    private fun jwt(claims: Map<String, Any>): Jwt = Jwt.withTokenValue("token")
        .header("alg", "none")
        .subject("user")
        .claims { it.putAll(claims) }
        .build()
}