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

import java.io.Serial;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;

/**
 * A {@link SQLException SQL exception} that aims to match Neo4j GQL errors. Use the
 * {@code with...} functions of {@link Neo4jExceptionParameters} to describe it. They
 * don't create the exception themselves, so that they don't add unnecessary stack frames.
 *
 * @author Michael J. Simons
 * @since 6.4.0
 */
final class Neo4jException extends SQLException implements GqlStatusObject {

	@Serial
	private static final long serialVersionUID = 4192957098450787651L;

	@SuppressWarnings("serial") // Always holds the result of Map.copyOf, which is
								// serializable
	private final Map<String, String> diagnosticRecord;

	private final GqlStatusObject gqlCause;

	Neo4jException(Neo4jExceptionParameters parameters) {
		super(parameters.reason(), parameters.sqlState(), parameters.cause());

		this.diagnosticRecord = Map.copyOf(parameters.diagnosticRecord());
		this.gqlCause = parameters.gqlCause();
	}

	@Override
	public String gqlStatus() {
		return super.getSQLState();
	}

	@Override
	public String statusDescription() {
		return super.getMessage();
	}

	@Override
	public Map<String, String> diagnosticRecord() {
		return this.diagnosticRecord;
	}

	@Override
	public Optional<GqlStatusObject> cause() {
		return Optional.ofNullable(this.gqlCause);
	}

}
