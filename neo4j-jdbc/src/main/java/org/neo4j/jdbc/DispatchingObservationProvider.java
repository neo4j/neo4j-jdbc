/*
 * Copyright (c) 2023-2026 "Neo4j,"
 * Neo4j Sweden AB [https://neo4j.com]
 *
 * This file is part of Neo4j.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.neo4j.jdbc;

import java.net.URI;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import org.neo4j.bolt.connection.BoltProtocolVersion;
import org.neo4j.bolt.connection.observation.BoltExchangeObservation;
import org.neo4j.bolt.connection.observation.HttpExchangeObservation;
import org.neo4j.bolt.connection.observation.ImmutableObservation;
import org.neo4j.bolt.connection.observation.ObservationProvider;

/**
 * The transport and its connection providers are shared across all JDBC connections of a
 * driver, while tracers are configured per connection. This provider therefore holds no
 * state of its own and routes each exchange to the {@link TracingObservationProvider}
 * that created the parent observation, i.e. to the one owned by the originating
 * connection.
 *
 * @author Michael J. Simons
 */
enum DispatchingObservationProvider implements ObservationProvider {

	INSTANCE;

	@Override
	public BoltExchangeObservation boltExchange(ImmutableObservation observationParent, String host, int port,
			BoltProtocolVersion boltVersion, BiConsumer<String, String> setter) {
		if (observationParent instanceof TracingObservation tracingObservation) {
			return tracingObservation.owner().boltExchange(observationParent, host, port, boltVersion, setter);
		}
		return BoltConnectionObservations.NoopBoltExchangeObservation.INSTANCE;
	}

	@Override
	public HttpExchangeObservation httpExchange(ImmutableObservation observationParent, URI uri, String method,
			String uriTemplate, BiConsumer<String, String> setter) {
		if (observationParent instanceof TracingObservation tracingObservation) {
			return tracingObservation.owner().httpExchange(observationParent, uri, method, uriTemplate, setter);
		}
		return BoltConnectionObservations.NoopHttpExchangeObservation.INSTANCE;
	}

	@Override
	public ImmutableObservation scopedObservation() {
		// There is no connection-specific scope on the transport level
		return BoltConnectionObservations.NoopObservation.INSTANCE;
	}

	@Override
	public <T> T supplyInScope(ImmutableObservation observation, Supplier<T> supplier) {
		return supplier.get();
	}

}
