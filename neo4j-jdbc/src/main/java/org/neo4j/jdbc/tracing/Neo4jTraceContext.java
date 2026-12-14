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

/**
 * An opaque snapshot of the trace context that was active in a thread. It is created
 * through {@link Neo4jTracer#captureContext()} and can be passed to
 * {@link Neo4jTracer#start(String, java.util.Map, Neo4jTraceContext)} to start a child
 * span in a different thread, for example when a callback is executed on an I/O thread.
 *
 * @author Michael J. Simons
 * @since 6.16.0
 */
public interface Neo4jTraceContext {

}
