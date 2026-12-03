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

import com.ritense.iko.aggregateddataprofile.camel.AuthRoute
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.header.HeaderWriterFilter
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy

internal const val ADMIN_CSP_TEMPLATE =
    "default-src 'self'; " +
        "script-src {nonce} 'strict-dynamic' https: 'self'; " +
        // 'unsafe-inline' is required: Carbon (Lit-based) web components apply
        // dynamic inline style="" attributes at runtime, and CSP nonces/hashes
        // do not apply to style attributes. script-src stays strict.
        "style-src 'self' 'unsafe-inline' https://1.www.s81c.com https://unpkg.com https://cdnjs.cloudflare.com; " +
        "img-src 'self' data:; " +
        "font-src 'self' https:; " +
        "connect-src 'self' https:; " +
        "worker-src 'self'; " +
        "object-src 'none'; " +
        "base-uri 'self'"

@EnableWebSecurity
@Configuration
class SecurityConfig {
    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .csrf { it.disable() }
            .formLogin { it.disable() }
            .httpBasic { it.disable() }
            .logout { it.disable() }
            .addFilterBefore(CspNonceFilter(ADMIN_CSP_TEMPLATE), HeaderWriterFilter::class.java)
            .headers { headers ->
                headers.referrerPolicy { it.policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN) }
            }

        return http.build()
    }

    @Bean
    fun authRoute() = AuthRoute()
}