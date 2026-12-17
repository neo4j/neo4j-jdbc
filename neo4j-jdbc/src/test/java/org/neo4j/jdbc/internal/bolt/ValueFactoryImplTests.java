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
package org.neo4j.jdbc.internal.bolt;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.neo4j.bolt.connection.values.Type;
import org.neo4j.bolt.connection.values.Value;
import org.neo4j.bolt.connection.values.Vector;
import org.neo4j.jdbc.values.IntegerValue;
import org.neo4j.jdbc.values.MapValue;
import org.neo4j.jdbc.values.UnsupportedType;
import org.neo4j.jdbc.values.Values;
import org.neo4j.jdbc.values.VectorValue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ValueFactoryImplTests {

	@Test
	void vectorOfBoltValueMustWork() {
		var boltVector = new Vector() {

			@Override
			public Class<?> elementType() {
				return int.class;
			}

			@Override
			public Object elements() {
				return new int[] { 6, 6, 6 };
			}
		};
		var value = ValueFactoryImpl.INSTANCE.value(boltVector);
		assertThat(value).isNotNull();
		assertThat(value).isInstanceOf(VectorValue.class);
		var vector = ((VectorValue) value).asVector();
		assertThat(vector).isEqualTo(org.neo4j.jdbc.values.Vector.of(new int[] { 6, 6, 6 }));
	}

	@Test
	void vectorMustFailWithInvalidType() {
		var elements = new String[0];
		assertThatIllegalArgumentException().isThrownBy(() -> ValueFactoryImpl.INSTANCE.vector(String.class, elements))
			.withMessage("Element type java.lang.String is not a supported element type for vectors");
	}

	static Stream<Arguments> driverValuesShouldBeBoltValues() {
		return Stream.of(Arguments.of(Values.NULL, Type.NULL), Arguments.of(Values.value(true), Type.BOOLEAN),
				Arguments.of(Values.value(new byte[] { 1 }), Type.BYTES), Arguments.of(Values.value("x"), Type.STRING),
				Arguments.of(Values.value(1L), Type.INTEGER), Arguments.of(Values.value(1.0), Type.FLOAT),
				Arguments.of(Values.value(List.of(1L)), Type.LIST),
				Arguments.of(Values.value(Map.of("a", 1L)), Type.MAP),
				Arguments.of(Values.point(7203, 1.0, 2.0), Type.POINT),
				Arguments.of(Values.value(LocalDate.of(2026, 1, 1)), Type.DATE),
				Arguments.of(Values.value(OffsetTime.of(12, 0, 0, 0, ZoneOffset.UTC)), Type.TIME),
				Arguments.of(Values.value(LocalTime.NOON), Type.LOCAL_TIME),
				Arguments.of(Values.value(LocalDateTime.of(2026, 1, 1, 12, 0)), Type.LOCAL_DATE_TIME),
				Arguments.of(Values.value(ZonedDateTime.of(2026, 1, 1, 12, 0, 0, 0, ZoneOffset.UTC)), Type.DATE_TIME),
				Arguments.of(Values.isoDuration(1, 2, 3, 4), Type.DURATION),
				Arguments.of(org.neo4j.jdbc.values.Vector.of(new int[] { 1 }).asValue(), Type.VECTOR),
				Arguments.of(Values.value(UUID.randomUUID()), Type.UUID),
				Arguments.of(new UnsupportedType("foo", "6.0", null).asValue(), Type.UNSUPPORTED));
	}

	@ParameterizedTest
	@MethodSource
	void driverValuesShouldBeBoltValues(org.neo4j.jdbc.values.Value value, Type expectedType) {
		var boltValue = ValueFactoryImpl.INSTANCE.value(value);
		assertThat(boltValue).isSameAs(value);
		assertThat(boltValue.boltValueType()).isEqualTo(expectedType);
	}

	@Test
	void shouldNotWrapScalars() {
		var factory = ValueFactoryImpl.INSTANCE;
		assertThat(factory.value(23L)).isInstanceOf(IntegerValue.class)
			.isEqualTo(Values.value(23L))
			.extracting(Value::asLong)
			.isEqualTo(23L);
		assertThat(factory.value(true)).isSameAs(Values.value(true));
		assertThat(factory.value("x").asString()).isEqualTo("x");
		assertThat(factory.value(1.5).asDouble()).isEqualTo(1.5);
	}

	@Test
	void nullsShouldBecomeNullValues() {
		var factory = ValueFactoryImpl.INSTANCE;
		assertThat(factory.value((Object) null)).isSameAs(Values.NULL);
		assertThat(factory.value((String) null)).isSameAs(Values.NULL);
		assertThat(factory.value((byte[]) null)).isSameAs(Values.NULL);
		assertThat(factory.value((LocalDate) null)).isSameAs(Values.NULL);
		assertThat(factory.value((Map<String, Value>) null)).isSameAs(Values.NULL);
		assertThat(factory.value((List<Value>) null)).isSameAs(Values.NULL);
	}

	@Test
	void mapsShouldBeUsableFromBothSides() {
		var factory = ValueFactoryImpl.INSTANCE;
		var decoded = new HashMap<String, Value>();
		decoded.put("a", factory.value(1L));
		decoded.put("b", factory.value("x"));

		var value = factory.value(decoded);
		assertThat(value).isInstanceOf(MapValue.class);
		assertThat(value.boltValueType()).isEqualTo(Type.MAP);
		assertThat(value.size()).isEqualTo(2);
		assertThat(value.getBoltValue("a").asLong()).isOne();
		assertThat(value.asBoltMap()).isEqualTo(decoded);
		assertThat(value.boltValues()).containsExactlyInAnyOrderElementsOf(decoded.values());
		assertThat(((org.neo4j.jdbc.values.Value) value).asMap()).isEqualTo(Map.of("a", 1L, "b", "x"));
	}

	@Test
	void listsShouldBeUsableFromBothSides() {
		var factory = ValueFactoryImpl.INSTANCE;
		var value = factory.value(List.of(factory.value(1L), factory.value(2L)));
		assertThat(value.boltValueType()).isEqualTo(Type.LIST);
		assertThat(value.boltValues()).extracting(Value::asLong).containsExactly(1L, 2L);
		assertThat(((org.neo4j.jdbc.values.Value) value).asList()).containsExactly(1L, 2L);
	}

	@Test
	void mapsOfForeignBoltValuesShouldBeConverted() {
		var factory = ValueFactoryImpl.INSTANCE;
		var foreign = new LegacyStyleValue(factory.value(42L));
		var value = factory.value(Map.<String, Value>of("a", foreign));
		assertThat(((org.neo4j.jdbc.values.Value) value).get("a").asLong()).isEqualTo(42L);
	}

	@Test
	void entitiesShouldKeepTheirProperties() {
		var factory = ValueFactoryImpl.INSTANCE;
		var node = factory.node(1, "4:x:1", List.of("Person"), Map.of("name", factory.value("Alice")));
		var relationship = factory.relationship(2, "5:x:2", 1, "4:x:1", 3, "4:x:3", "KNOWS",
				Map.of("since", factory.value(2020L)));

		assertThat(((org.neo4j.jdbc.values.Node) node).asMap()).isEqualTo(Map.of("name", "Alice"));
		assertThat(((org.neo4j.jdbc.values.Relationship) relationship).asMap()).isEqualTo(Map.of("since", 2020L));
		assertThat(factory.value(node).boltValueType()).isEqualTo(Type.NODE);
		assertThat(factory.value(relationship).boltValueType()).isEqualTo(Type.RELATIONSHIP);
	}

	@Test
	void boltSpecificAccessorsShouldWork() {
		var factory = ValueFactoryImpl.INSTANCE;

		var point = factory.point(4979, 1.0, 2.0, 3.0).asBoltPoint();
		assertThat(point.srid()).isEqualTo(4979);
		assertThat(point.z()).isEqualTo(3.0);

		var duration = factory.isoDuration(1, 2, 3, 4).asBoltIsoDuration();
		assertThat(duration.months()).isOne();
		assertThat(duration.nanoseconds()).isEqualTo(4);

		var vector = factory.vector(double.class, new double[] { 1.0, 2.0 }).asBoltVector();
		assertThat(vector.elementType()).isEqualTo(double.class);
		assertThat(vector.elements()).isEqualTo(new double[] { 1.0, 2.0 });
	}

	@Test
	void adaptedParametersShouldBeDriverValues() {
		var parameters = new HashMap<String, Object>();
		parameters.put("a", 1L);
		parameters.put("b", null);
		parameters.put("c", Values.value("x"));
		var adapted = BoltAdapters.adaptMap(parameters);
		assertThat(adapted.values()).allMatch(org.neo4j.jdbc.values.Value.class::isInstance);
		assertThat(adapted.get("b")).isSameAs(Values.NULL);
		assertThat(adapted.get("c")).isSameAs(parameters.get("c"));
	}

	/**
	 * A Bolt value that is not a driver value, delegating to one.
	 */
	private record LegacyStyleValue(Value delegate) implements Value, org.neo4j.jdbc.values.AsValue {

		@Override
		public org.neo4j.jdbc.values.Value asValue() {
			return (org.neo4j.jdbc.values.Value) this.delegate;
		}

		@Override
		public Type boltValueType() {
			return this.delegate.boltValueType();
		}

		@Override
		public boolean asBoolean() {
			return this.delegate.asBoolean();
		}

		@Override
		public byte[] asByteArray() {
			return this.delegate.asByteArray();
		}

		@Override
		public String asString() {
			return this.delegate.asString();
		}

		@Override
		public long asLong() {
			return this.delegate.asLong();
		}

		@Override
		public double asDouble() {
			return this.delegate.asDouble();
		}

		@Override
		public LocalDate asLocalDate() {
			return this.delegate.asLocalDate();
		}

		@Override
		public OffsetTime asOffsetTime() {
			return this.delegate.asOffsetTime();
		}

		@Override
		public LocalTime asLocalTime() {
			return this.delegate.asLocalTime();
		}

		@Override
		public LocalDateTime asLocalDateTime() {
			return this.delegate.asLocalDateTime();
		}

		@Override
		public ZonedDateTime asZonedDateTime() {
			return this.delegate.asZonedDateTime();
		}

		@Override
		public org.neo4j.bolt.connection.values.IsoDuration asBoltIsoDuration() {
			return this.delegate.asBoltIsoDuration();
		}

		@Override
		public org.neo4j.bolt.connection.values.Point asBoltPoint() {
			return this.delegate.asBoltPoint();
		}

		@Override
		public Map<String, Value> asBoltMap() {
			return this.delegate.asBoltMap();
		}

		@Override
		public Vector asBoltVector() {
			return this.delegate.asBoltVector();
		}

		@Override
		public UUID asUUID() {
			return this.delegate.asUUID();
		}

		@Override
		public boolean isNull() {
			return this.delegate.isNull();
		}

		@Override
		public boolean isEmpty() {
			return this.delegate.isEmpty();
		}

		@Override
		public Iterable<String> keys() {
			return this.delegate.keys();
		}

		@Override
		public int size() {
			return this.delegate.size();
		}

		@Override
		public Value getBoltValue(String key) {
			return this.delegate.getBoltValue(key);
		}

		@Override
		public Iterable<Value> boltValues() {
			return this.delegate.boltValues();
		}

		@Override
		public boolean containsKey(String key) {
			return this.delegate.containsKey(key);
		}

	}

}
