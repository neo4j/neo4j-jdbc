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

import java.util.Map;

/**
 * This interface is meant to be a small abstraction over spans, with enough functionality
 * needed in the core of the driver. Spans are created by {@link Neo4jTracer} and
 * depending on method used spans may have their scope closed automatically when they are
 * ended.
 *
 * @author Michael J. Simons
 * @since 6.3.0
 */
public interface Neo4jSpan {

	/**
	 * Returns the span id.
	 * @return the span id
	 * @since 6.17.0
	 */
	default String spanId() {
		return null;
	}

	/**
	 * Annotates a point in time on this span.
	 * @param name the name of the event pointing to in the new annotation
	 */
	void annotate(String name);

	/**
	 * Record the error for this span.
	 * @param throwable the error
	 * @since 6.17.0
	 */
	default void error(Throwable throwable) {
		// noop for backwards compatibility
	}

	/**
	 * Adds the provided tags and ends this span. If the span was created with automatic
	 * scope management, its scope is closed as well.
	 * @param tags optional tags, should be {@literal null} safe
	 * @since 6.17.0
	 */
	default void end(Map<String, String> tags) {
		// tags ignored for backwards compatibility
		end();
	}

	/**
	 * Ends this span. If the span was created with automatic scope management, its scope
	 * is closed as well.
	 */
	void end();

}
