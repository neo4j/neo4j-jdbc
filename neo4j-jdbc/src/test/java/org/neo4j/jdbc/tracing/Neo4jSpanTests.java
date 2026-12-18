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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

/**
 * Tests the default methods of {@link Neo4jSpan} that are in place for implementations
 * written against an older version of this driver.
 */
class Neo4jSpanTests {

	private final MinimalSpan span = new MinimalSpan();

	@Test
	void spanIdShouldDefaultToNull() {

		assertThat(this.span.spanId()).isNull();
	}

	@Test
	void errorShouldDefaultToNoop() {

		assertThatNoException().isThrownBy(() -> this.span.error(new IllegalStateException("boom")));
		assertThat(this.span.ended).isZero();
		assertThat(this.span.annotations).isEmpty();
	}

	@ParameterizedTest
	@NullSource
	void endWithTagsShouldIgnoreTagsAndDelegate(Map<String, String> tags) {

		this.span.end(tags);

		assertThat(this.span.ended).isOne();
	}

	@Test
	void endWithTagsShouldIgnoreTags() {

		this.span.end(Map.of("a", "b"));

		assertThat(this.span.ended).isOne();
	}

	@Test
	void abstractMethodsShouldNotBeTouchedByDefaults() {

		this.span.annotate("whatever");
		this.span.end();

		assertThat(this.span.annotations).containsExactly("whatever");
		assertThat(this.span.ended).isOne();
	}

	/**
	 * An implementation providing nothing but the methods that have been there since
	 * {@literal 6.3.0}.
	 */
	private static final class MinimalSpan implements Neo4jSpan {

		private final List<String> annotations = new ArrayList<>();

		private int ended;

		@Override
		public void annotate(String name) {
			this.annotations.add(name);
		}

		@Override
		public void end() {
			++this.ended;
		}

	}

}
