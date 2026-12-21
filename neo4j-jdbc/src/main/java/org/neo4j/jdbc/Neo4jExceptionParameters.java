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

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import org.neo4j.bolt.connection.exception.BoltConnectionAcquisitionException;
import org.neo4j.bolt.connection.exception.BoltFailureException;
import org.neo4j.bolt.connection.exception.BoltGqlErrorException;
import org.neo4j.bolt.connection.exception.BoltServiceUnavailableException;
import org.neo4j.bolt.connection.exception.BoltTransientException;

/**
 * Parameters for creating {@link Neo4jException} and {@link Neo4jTransientException}. The
 * static {@code with...} functions centralize how {@link SQLException SQL exceptions}
 * that aim to match Neo4j GQL errors are described. Callers create the exception
 * themselves, so that no factory method adds a stack frame to it.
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
	 * Codes in the {@literal TransientError} class that are not retryable. The Neo4j Java
	 * Driver maps those to non-retryable exceptions, too.
	 */
	private static final Set<String> NON_RETRYABLE_TRANSIENT_ERRORS = Set
		.of("Neo.TransientError.Transaction.Terminated", "Neo.TransientError.Transaction.LockClientStopped");

	/**
	 * Creates parameters for a non-transient exception with the given SQL state, without
	 * a diagnostic record and without a GQL cause.
	 * @param reason the reason for the exception
	 * @param sqlState the SQL state, usually a GQL status code
	 * @param cause the cause, can be {@literal null}
	 * @return new parameters
	 */
	static Neo4jExceptionParameters withSqlState(String reason, String sqlState, Throwable cause) {
		return new Neo4jExceptionParameters(reason, sqlState, cause, Map.of(), null, false);
	}

	/**
	 * Creates parameters from a cause that potentially carries a Bolt error with GQL
	 * errors from the transactions or falls down to wrapping the cause into a SQL
	 * exception.
	 * @param cause the cause to check for "real" GQL errors
	 * @return new parameters
	 */
	static Neo4jExceptionParameters withCause(Throwable cause) {
		return withMessageAndCause(null, cause);
	}

	/**
	 * Creates parameters from a cause that potentially carries a Bolt error with GQL
	 * errors from the transactions or falls down to wrapping the cause into a SQL
	 * exception.
	 * @param message can be null, only used when there's no underlying bolt issue
	 * @param cause the cause to check for "real" GQL errors
	 * @return new parameters
	 */
	static Neo4jExceptionParameters withMessageAndCause(String message, Throwable cause) {
		cause = unwrap(cause);
		if (cause instanceof BoltGqlErrorException gqlErrorException && gqlErrorException.gqlStatus() != null) {
			var sqlState = gqlErrorException.gqlStatus();
			String reason;
			// Those are general processing exceptions with really not helpful status
			// message, so we add the message of the original cause
			if (GQLError.isCatchAll(gqlErrorException)) {
				reason = String.format("%s (%s)", gqlErrorException.statusDescription(), cause.getMessage());
			}
			else {
				reason = gqlErrorException.statusDescription();
			}

			return new Neo4jExceptionParameters(reason, sqlState, cause,
					GqlStatusObjectImpl.adaptDiagnosticRecord(gqlErrorException),
					gqlErrorException.gqlCause().map(GqlStatusObjectImpl::of).orElse(null), isTransient(cause));
		}

		var parameters = GQLError.$50N42.causedBy(cause).withMessage((message != null) ? message : cause.getMessage());
		return isTransient(cause) ? parameters.asTransient() : parameters;
	}

	/**
	 * Creates parameters for an internal error.
	 * @param ex the internal error
	 * @return new parameters
	 */
	static Neo4jExceptionParameters withInternal(Exception ex) {
		return withInternal(ex, ex.getMessage());
	}

	/**
	 * Creates parameters for an internal error.
	 * @param ex the internal error
	 * @param msg the message to use
	 * @return new parameters
	 */
	static Neo4jExceptionParameters withInternal(Exception ex, String msg) {
		return GQLError.$50N00.causedBy(ex).withTemplatedMessage(ex.getClass().getName(), msg);
	}

	/**
	 * This exists to encapsulate the use of "raw" {@link SQLException SQL exceptions}.
	 * @param reason the reason for the new exception
	 * @return new parameters
	 */
	static Neo4jExceptionParameters withReason(String reason) {
		return GQLError.$50N42.withMessage(reason);
	}

	private static Throwable unwrap(Throwable cause) {
		var result = cause;
		while ((result instanceof CompletionException || result instanceof ExecutionException)
				&& result.getCause() != null) {
			result = result.getCause();
		}
		return result;
	}

	/**
	 * Mirrors the cases in which the Neo4j Java Driver creates exceptions that implement
	 * {@code org.neo4j.driver.exceptions.RetryableException}.
	 * @param cause the cause to check
	 * @return {@literal true} if the failure is worth retrying
	 */
	private static boolean isTransient(Throwable cause) {
		if (cause instanceof BoltFailureException boltFailureException) {
			var code = boltFailureException.code();
			if (code == null) {
				return false;
			}
			return (code.startsWith("Neo.TransientError.") && !NON_RETRYABLE_TRANSIENT_ERRORS.contains(code))
					|| "Neo.ClientError.Security.AuthorizationExpired".equalsIgnoreCase(code);
		}
		return cause instanceof BoltServiceUnavailableException || cause instanceof BoltTransientException
				|| cause instanceof BoltConnectionAcquisitionException;
	}

	/**
	 * Returns a copy of these parameters, marked as transient.
	 * @return a copy of these parameters, marked as transient
	 */
	Neo4jExceptionParameters asTransient() {
		return new Neo4jExceptionParameters(this.reason, this.sqlState, this.cause, this.diagnosticRecord,
				this.gqlCause, true);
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
