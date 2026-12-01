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

package com.ritense.iko.aggregateddataprofile.camel

import com.ritense.iko.camel.IkoConstants.Properties.RELATION_RELATION_PROPERTY_NAME_PROPERTY
import org.apache.camel.AggregationStrategy
import org.apache.camel.Exchange

object MapAggregator : AggregationStrategy {
    override fun aggregate(
        oldExchange: Exchange?,
        newExchange: Exchange?,
    ): Exchange {
        checkNotNull(newExchange)
        // Detect error
        val exception = newExchange.getProperty(Exchange.EXCEPTION_CAUGHT)
        if (exception != null) {
            throw exception as Exception
        }

        val key = newExchange.getVariable(RELATION_RELATION_PROPERTY_NAME_PROPERTY, String::class.java)
        val value = newExchange.getIn().body

        return if (oldExchange == null) {
            newExchange.getIn().body = mutableMapOf(key to value)
            newExchange
        } else {
            val map = oldExchange.getIn().getBody(MutableMap::class.java) as MutableMap<String?, Any?>
            map[key] = value
            oldExchange
        }
    }
}