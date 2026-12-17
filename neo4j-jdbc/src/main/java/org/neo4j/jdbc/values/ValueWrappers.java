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
package org.neo4j.jdbc.values;

import java.util.Map;
import java.util.function.Function;

/**
 * Internal factories that create values without copying their input. They are not part of
 * the public API and are only accessed reflectively from the Bolt integration, which
 * hands over freshly decoded collections that nobody else holds on to.
 *
 * @author Neo4j Drivers Team
 */
final class ValueWrappers {

	/**
	 * Wraps a map of values into a {@link MapValue} without copying it.
	 */
	@SuppressWarnings("unused") // The field is reflected upon
	static final Function<Map<String, Value>, Value> MAP = MapValue::new;

	private ValueWrappers() {
	}

}
