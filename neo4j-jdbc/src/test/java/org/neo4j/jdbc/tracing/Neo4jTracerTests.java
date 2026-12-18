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

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.Mockito.mock;

/**
 * Tests the default methods of {@link Neo4jTracer} that are in place for implementations
 * written against an older version of this driver.
 */
class Neo4jTracerTests {

	/**
	 * An implementation providing nothing but the method that has been there since
	 * {@literal 6.3.0}.
	 */
	private final Neo4jTracer tracer = (name, tags) -> mock(Neo4jSpan.class);

	@Test
	void startClientWithoutScopeShouldDefaultToANoopSpan() {

		Map<String, String> propagated = new LinkedHashMap<>();
		var span = this.tracer.startClientWithoutScope("bolt exchange", Map.of("a", "b"), propagated::put);

		assertThat(span).isNotNull();
		assertThat(span.spanId()).isNull();
		assertThatNoException().isThrownBy(() -> span.annotate("whatever"));
		assertThatNoException().isThrownBy(() -> span.error(new IllegalStateException("boom")));
		assertThatNoException().isThrownBy(() -> span.end(Map.of("c", "d")));
		assertThatNoException().isThrownBy(span::end);
		assertThat(propagated).isEmpty();
	}

	@Test
	void currentSpanShouldDefaultToNull() {

		assertThat(this.tracer.currentSpan()).isNull();
	}

	@Test
	void withSpanShouldDefaultToANoopScope() {

		for (var span : new Neo4jSpan[] { null, mock(Neo4jSpan.class) }) {
			var scope = this.tracer.withSpan(span);
			assertThat(scope).isNotNull();
			assertThatNoException().isThrownBy(scope::close);
		}
	}

	@Test
	void startShouldBeTheOnlyAbstractMethod() {

		assertThat(this.tracer.start("test", Map.of())).isNotNull();
	}

}
