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

import java.util.HashMap;
import java.util.Map;

/**
 * Parameters for creating {@link Neo4jException} and {@link Neo4jTransientException}.
 * Callers create the exception themselves, so that no factory method adds a stack frame
 * to it.
 *
 * @param reason the reason for the exception
 * @param sqlState the SQL state, usually a GQL status code
 * @param cause the cause, can be {@literal null}
 * @param diagnosticRecord the GQL diagnostic record
 * @param gqlCause the GQL cause, can be {@literal null}
 * @param isTransient {@literal true} if the Neo4j Java Driver would retry the failure (in
 * other words, it would raise a {@code RetryableException}), in which case a
 * {@link Neo4jTransientException} should be thrown
 * @author Michael J. Simons
 * @since 6.17.0
 */
record Neo4jExceptionParameters(String reason, String sqlState, Throwable cause, Map<String, String> diagnosticRecord,
		GqlStatusObject gqlCause, boolean isTransient) {

	/**
	 * Creates parameters for a non-transient exception without a diagnostic record and
	 * without a GQL cause.
	 * @param reason the reason for the exception
	 * @param sqlState the SQL state, usually a GQL status code
	 * @param cause the cause, can be {@literal null}
	 * @return new parameters
	 */
	static Neo4jExceptionParameters of(String reason, String sqlState, Throwable cause) {
		return new Neo4jExceptionParameters(reason, sqlState, cause, Map.of(), null, false);
	}

	/**
	 * Creates new parameters.
	 * @param reason the reason for the exception
	 * @param sqlState the SQL state, usually a GQL status code
	 * @param cause the cause, can be {@literal null}
	 * @param diagnosticRecord the GQL diagnostic record
	 * @param gqlCause the GQL cause, can be {@literal null}
	 * @param isTransient {@literal true} if the failure is worth retrying
	 * @return new parameters
	 */
	static Neo4jExceptionParameters of(String reason, String sqlState, Throwable cause,
			Map<String, String> diagnosticRecord, GqlStatusObject gqlCause, boolean isTransient) {
		return new Neo4jExceptionParameters(reason, sqlState, cause, diagnosticRecord, gqlCause, isTransient);
	}

	/**
	 * Returns a copy of these parameters, marked as transient.
	 * @return a copy of these parameters, marked as transient
	 */
	Neo4jExceptionParameters asTransient() {
		return of(this.reason, this.sqlState, this.cause, this.diagnosticRecord, this.gqlCause, true);
	}

	/**
	 * Returns the diagnostic record as hash map, so that it can be stored in a
	 * serializable field.
	 * @return the diagnostic record as hash map
	 */
	HashMap<String, String> diagnosticRecordAsHashMap() {
		return (this.diagnosticRecord instanceof HashMap<String, String> hm) ? hm
				: new HashMap<>(this.diagnosticRecord);
	}

}
