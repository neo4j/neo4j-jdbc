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

import java.util.Objects;

import org.neo4j.bolt.connection.observation.ImmutableObservation;
import org.neo4j.jdbc.tracing.Neo4jSpan;

record TracingObservation(Neo4jSpan span, TracingObservationProvider owner) implements ImmutableObservation {

	TracingObservation(Neo4jSpan span, TracingObservationProvider owner) {
		this.span = Objects.requireNonNull(span);
		this.owner = Objects.requireNonNull(owner);
	}

	/**
	 * {@return the provider that created this observation and that knows whether its span
	 * is managed}
	 */
	@Override
	public TracingObservationProvider owner() {
		return this.owner;
	}

}
