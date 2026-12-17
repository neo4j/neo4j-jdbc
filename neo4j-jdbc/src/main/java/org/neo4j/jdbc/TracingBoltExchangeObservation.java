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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.neo4j.bolt.connection.observation.BoltExchangeObservation;
import org.neo4j.jdbc.tracing.Neo4jSpan;

final class TracingBoltExchangeObservation implements BoltExchangeObservation {

	private final Neo4jSpan span;

	private final List<String> messageNames = Collections.synchronizedList(new ArrayList<>());

	TracingBoltExchangeObservation(Neo4jSpan span) {
		this.span = Objects.requireNonNull(span);
	}

	@Override
	public BoltExchangeObservation onWrite(String messageName) {
		this.messageNames.add(messageName);
		return this;
	}

	@Override
	public BoltExchangeObservation onRecord() {
		return this;
	}

	@Override
	public BoltExchangeObservation onSummary(String messageName) {
		this.span.annotate("%s summary".formatted(messageName));
		return this;
	}

	@Override
	public BoltExchangeObservation error(Throwable error) {
		this.span.error(error);
		return this;
	}

	@Override
	public void stop() {
		var tags = Map.<String, String>of();
		if (!this.messageNames.isEmpty()) {
			var messages = this.messageNames.toString();
			tags = Map.of("neo4j.bolt.messages", messages);
		}
		this.span.end(tags);
	}

}
