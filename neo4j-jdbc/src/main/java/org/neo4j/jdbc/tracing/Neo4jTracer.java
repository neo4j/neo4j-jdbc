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
package org.neo4j.jdbc.tracing;

import java.io.Closeable;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * This interface is used by the Neo4j JDBC tracing to turn events provided by the driver
 * into traces and spans that can be worked on. The default implementation is shipped from
 * the neo4j-jdbc-tracing jar.
 *
 * @author Michael J. Simons
 * @since 6.3.0
 */
public interface Neo4jTracer {

	/**
	 * Starts a new span in the current thread. If there's already an ongoing span in the
	 * same thread, it shall start the new span as a child of the ongoing one. The new
	 * span is expected to be started and put into context.
	 * @param name the name of the span to start
	 * @param tags optional list of tags, should be {@literal null} safe
	 * @return a new span
	 */
	Neo4jSpan start(String name, Map<String, String> tags);

	/**
	 * Starts a new CLIENT kind span with without making putting it in scope. If there's
	 * already an ongoing span in the same thread, it shall start the new span as a child
	 * of the ongoing one. Use {@link #withSpan(Neo4jSpan)} to explicitly make it current
	 * when needed. This method is intended for asynchronous operations where span
	 * creation and completion may happen on different threads.
	 * @param name the name of the span to start
	 * @param tags optional list of tags, should be {@literal null} safe
	 * @param setter the setter accepting Trace Context propagation, only
	 * {@literal "traceparent"} and {@literal "tracestate"} entries are supported
	 * @return a new span
	 * @since 6.17.0
	 */
	default Neo4jSpan startClientWithoutScope(String name, Map<String, String> tags,
			BiConsumer<String, String> setter) {
		// noop for backwards compatibility
		return new Neo4jSpan() {
			@Override
			public String spanId() {
				return "";
			}

			@Override
			public void annotate(String name) {

			}

			@Override
			public void end() {

			}
		};
	}

	/**
	 * Returns the span currently in scope in the calling thread if available.
	 * @return the current span, or {@literal null} when unavailable
	 * @since 6.17.0
	 */
	default Neo4jSpan currentSpan() {
		return null;
	}

	/**
	 * Makes the given span current in the calling thread. The returned scope restores the
	 * previous state when closed.
	 * @param span the span to make current, should be {@literal null} safe
	 * @return a scope that restores the previous state when closed
	 * @since 6.17.0
	 */
	default Neo4jTracer.SpanInScope withSpan(Neo4jSpan span) {
		return () -> {
		};
	}

	/**
	 * Represents a span scope. Closing the scope restores the previous state.
	 *
	 * @since 6.17.0
	 */
	interface SpanInScope extends Closeable {

		@Override
		void close();

	}

}
