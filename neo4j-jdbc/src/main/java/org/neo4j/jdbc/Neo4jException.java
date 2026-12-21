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
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import org.neo4j.bolt.connection.exception.BoltConnectionAcquisitionException;
import org.neo4j.bolt.connection.exception.BoltFailureException;
import org.neo4j.bolt.connection.exception.BoltGqlErrorException;
import org.neo4j.bolt.connection.exception.BoltServiceUnavailableException;
import org.neo4j.bolt.connection.exception.BoltTransientException;

/**
 * Tooling to centralize creation of {@link SQLException SQL exceptions}, that aim to
 * match Neo4j GQL errors. The class itself is essentially a wrapper created to avoid the
 * construction of the exception inside the builder functions to avoid adding unnessary
 * stack frames.
 *
 * @author Michael J. Simons
 * @since 6.4.0
 */
final class Neo4jException extends SQLException implements GqlStatusObject {

	@Serial
	private static final long serialVersionUID = 4192957098450787651L;

	/**
	 * Codes in the {@literal TransientError} class that are not retryable. The Neo4j Java
	 * Driver maps those to non-retryable exceptions, too.
	 */
	private static final Set<String> NON_RETRYABLE_TRANSIENT_ERRORS = Set
		.of("Neo.TransientError.Transaction.Terminated", "Neo.TransientError.Transaction.LockClientStopped");

	/**
	 * Creates a new exception from the given cause, in the same way as
	 * {@link #withCause(Throwable)} does. If the Neo4j Java Driver would retry the
	 * underlying failure (in other words, it would raise a {@code RetryableException}),
	 * the result is a {@link Neo4jTransientException}, otherwise a
	 * {@link Neo4jException}.
	 * @param cause the cause to check for "real" GQL errors and retryable failures
	 * @return the exception to be thrown
	 */
	static SQLException fromCause(Throwable cause) {
		return fromCause(null, cause);
	}

	/**
	 * Creates a new exception from the given cause, in the same way as
	 * {@link #withMessageAndCause(String, Throwable)} does. If the Neo4j Java Driver
	 * would retry the underlying failure (in other words, it would raise a
	 * {@code RetryableException}), the result is a {@link Neo4jTransientException},
	 * otherwise a {@link Neo4jException}.
	 * @param message can be null, only used when there's no underlying bolt issue
	 * @param cause the cause to check for "real" GQL errors and retryable failures
	 * @return the exception to be thrown
	 */
	static SQLException fromCause(String message, Throwable cause) {
		var actualCause = unwrap(cause);
		var args = withMessageAndCause(message, actualCause);
		return isTransient(actualCause) ? new Neo4jTransientException(args) : new Neo4jException(args);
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
	 * Creates a new exception from a cause that potentially carries a Bolt error with GQL
	 * errors from the transactions or falls down to wrapping the cause into a SQL
	 * exception.
	 * @param cause the cause to check for "real" GQL errors
	 * @return the exception to be thrown
	 */
	static Args withCause(Throwable cause) {
		return withMessageAndCause(null, cause);
	}

	/**
	 * Creates a new exception from a cause that potentially carries a Bolt error with GQL
	 * errors from the transactions or falls down to wrapping the cause into a SQL
	 * exception.
	 * @param message can be null, only used when there's no underlying bolt issue
	 * @param cause the cause to check for "real" GQL errors
	 * @return the exception to be thrown
	 */
	static Args withMessageAndCause(String message, Throwable cause) {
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

			return new Args(reason, sqlState, cause, GqlStatusObjectImpl.adaptDiagnosticRecord(gqlErrorException),
					gqlErrorException.gqlCause().map(GqlStatusObjectImpl::of).orElse(null));
		}

		return GQLError.$50N42.causedBy(cause).withMessage((message != null) ? message : cause.getMessage());
	}

	static Args withInternal(Exception ex) {
		return withInternal(ex, ex.getMessage());
	}

	static Args withInternal(Exception ex, String msg) {
		return GQLError.$50N00.causedBy(ex).withTemplatedMessage(ex.getClass().getName(), msg);
	}

	/**
	 * This exists to encapsulate the use of "raw" {@link SQLException SQL exceptions}.
	 * @param reason the reason for the new exception
	 * @return the exception to be thrown
	 */
	static Args withReason(String reason) {
		return GQLError.$50N42.withMessage(reason);
	}

	private final HashMap<String, String> diagnosticRecord;

	private final GqlStatusObject gqlCause;

	Neo4jException(Args args) {
		super(args.reason(), args.sqlState(), args.cause());

		this.diagnosticRecord = args.diagnosticRecordAsHashMap();
		this.gqlCause = args.gqlCause();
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
		return Map.copyOf(this.diagnosticRecord);
	}

	@Override
	public Optional<GqlStatusObject> cause() {
		return Optional.ofNullable(this.gqlCause);
	}

	record Args(String reason, String sqlState, Throwable cause, Map<String, String> diagnosticRecord,
			GqlStatusObject gqlCause) {

		Args(String reason, String sqlState, Throwable cause) {
			this(reason, sqlState, cause, Map.of(), null);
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

}
