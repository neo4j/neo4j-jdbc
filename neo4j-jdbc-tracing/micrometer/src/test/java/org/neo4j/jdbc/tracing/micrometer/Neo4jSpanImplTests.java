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
package org.neo4j.jdbc.tracing.micrometer;

import java.util.LinkedHashMap;
import java.util.Map;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.test.simple.SimpleSpan;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class Neo4jSpanImplTests {

	@Test
	void spanIdShouldBeDelegated() {

		var span = new SimpleSpan();
		span.context().setSpanId("4711");

		assertThat(new Neo4jSpanImpl(span, null).spanId()).isEqualTo("4711");
	}

	@Test
	void spanShouldBeExposed() {

		var span = new SimpleSpan();

		assertThat(new Neo4jSpanImpl(span, null).span()).isSameAs(span);
	}

	@Test
	void annotateShouldCreateEvent() {

		var span = new SimpleSpan();
		new Neo4jSpanImpl(span, null).annotate("whatever");

		assertThat(span.getEvents()).map(Map.Entry::getValue).containsExactly("whatever");
	}

	@Test
	void errorShouldBeDelegated() {

		var span = new SimpleSpan();
		var failure = new IllegalStateException("boom");
		new Neo4jSpanImpl(span, null).error(failure);

		assertThat(span.getError()).isSameAs(failure);
	}

	@Test
	void endShouldApplyTagsCloseScopeAndEndInThatOrder() {

		var span = mock(Span.class);
		var scope = mock(Tracer.SpanInScope.class);
		given(span.tag("a", "b")).willReturn(span);

		var tags = new LinkedHashMap<String, String>();
		tags.put("a", "b");
		new Neo4jSpanImpl(span, scope).end(tags);

		InOrder inOrder = inOrder(span, scope);
		inOrder.verify(span).tag("a", "b");
		inOrder.verify(scope).close();
		inOrder.verify(span).end();
		inOrder.verifyNoMoreInteractions();
	}

	@Test
	void endShouldApplyAllTags() {

		var span = new SimpleSpan();
		new Neo4jSpanImpl(span, null).end(Map.of("a", "b", "c", "d"));

		assertThat(span.getTags()).containsOnly(entry("a", "b"), entry("c", "d"));
		assertThat(span.getEndTimestamp()).isNotNull();
	}

	@Test
	void endShouldDealWithNullTags() {

		var span = mock(Span.class);
		var scope = mock(Tracer.SpanInScope.class);

		new Neo4jSpanImpl(span, scope).end(null);

		verify(scope).close();
		verify(span).end();
		verify(span, never()).tag(anyString(), anyString());
	}

	@Test
	void endShouldDealWithoutScope() {

		var span = mock(Span.class);

		assertThatNoException().isThrownBy(() -> new Neo4jSpanImpl(span, null).end(Map.of()));
		verify(span).end();
	}

	@Test
	void endWithoutArgumentsShouldNotApplyTags() {

		var span = mock(Span.class);
		var scope = mock(Tracer.SpanInScope.class);

		new Neo4jSpanImpl(span, scope).end();

		InOrder inOrder = inOrder(span, scope);
		inOrder.verify(scope).close();
		inOrder.verify(span).end();
		inOrder.verifyNoMoreInteractions();
	}

	@Test
	void noOperationShouldTouchTheScopeTwice() {

		var scope = mock(Tracer.SpanInScope.class);
		var span = new SimpleSpan();
		var neo4jSpan = new Neo4jSpanImpl(span, scope);

		neo4jSpan.annotate("a");
		neo4jSpan.error(new IllegalStateException());
		verifyNoInteractions(scope);

		neo4jSpan.end();
		verify(scope).close();
	}

}
