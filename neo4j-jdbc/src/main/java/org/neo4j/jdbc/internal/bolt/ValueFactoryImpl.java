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

import java.lang.invoke.MethodHandles;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import org.neo4j.bolt.connection.BoltProtocolVersion;
import org.neo4j.bolt.connection.values.Node;
import org.neo4j.bolt.connection.values.Path;
import org.neo4j.bolt.connection.values.Relationship;
import org.neo4j.bolt.connection.values.Segment;
import org.neo4j.bolt.connection.values.Type;
import org.neo4j.bolt.connection.values.Value;
import org.neo4j.bolt.connection.values.ValueFactory;
import org.neo4j.jdbc.values.UnsupportedDateTimeValue;
import org.neo4j.jdbc.values.UnsupportedType;
import org.neo4j.jdbc.values.Values;
import org.neo4j.jdbc.values.Vector;

/**
 * All values of the JDBC driver implement the Bolt connection value API directly, so this
 * factory just hands them out, without any additional adapter in between. Maps and lists
 * produced by the Bolt decoder are freshly allocated and are wrapped instead of copied.
 *
 * @author Neo4j Drivers Team
 */
enum ValueFactoryImpl implements ValueFactory {

	INSTANCE;

	private static final Value NULL_VALUE = asBoltValue(Values.NULL);

	private static final Function<Map<String, org.neo4j.jdbc.values.Value>, org.neo4j.jdbc.values.Value> MAP_WRAPPER = lookupMapWrapper();

	@SuppressWarnings("unchecked")
	private static Function<Map<String, org.neo4j.jdbc.values.Value>, org.neo4j.jdbc.values.Value> lookupMapWrapper() {
		try {
			var targetClass = Class.forName("org.neo4j.jdbc.values.ValueWrappers");
			var vh = MethodHandles.privateLookupIn(targetClass, MethodHandles.lookup())
				.findStaticVarHandle(targetClass, "MAP", Function.class);
			return (Function<Map<String, org.neo4j.jdbc.values.Value>, org.neo4j.jdbc.values.Value>) vh.get();
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException(ex);
		}
	}

	@Override
	public Value value(Object value) {
		if (value instanceof Value boltValue) {
			return boltValue;
		}
		return asBoltValue(Values.value(value));
	}

	@Override
	public Value value(boolean value) {
		return asBoltValue(Values.value(value));
	}

	@Override
	public Value value(long value) {
		return asBoltValue(Values.value(value));
	}

	@Override
	public Value value(double value) {
		return asBoltValue(Values.value(value));
	}

	@Override
	public Value value(byte[] values) {
		if (values == null) {
			return NULL_VALUE;
		}
		return asBoltValue(Values.value(values));
	}

	@Override
	public Value value(String value) {
		if (value == null) {
			return NULL_VALUE;
		}
		return asBoltValue(Values.value(value));
	}

	@Override
	public Value value(Map<String, Value> stringToValue) {
		if (stringToValue == null) {
			return NULL_VALUE;
		}
		return asBoltValue(MAP_WRAPPER.apply(asDriverMap(stringToValue)));
	}

	@Override
	@SuppressWarnings("unchecked")
	public Value value(List<Value> values) {
		if (values == null) {
			return NULL_VALUE;
		}
		return asBoltValue(Values.value((List<Object>) (List<?>) values));
	}

	@Override
	public Value value(LocalDate localDate) {
		if (localDate == null) {
			return NULL_VALUE;
		}
		return asBoltValue(Values.value(localDate));
	}

	@Override
	public Value value(OffsetTime offsetTime) {
		if (offsetTime == null) {
			return NULL_VALUE;
		}
		return asBoltValue(Values.value(offsetTime));
	}

	@Override
	public Value value(LocalTime localTime) {
		if (localTime == null) {
			return NULL_VALUE;
		}
		return asBoltValue(Values.value(localTime));
	}

	@Override
	public Value value(LocalDateTime localDateTime) {
		if (localDateTime == null) {
			return NULL_VALUE;
		}
		return asBoltValue(Values.value(localDateTime));
	}

	@Override
	public Value value(OffsetDateTime offsetDateTime) {
		if (offsetDateTime == null) {
			return NULL_VALUE;
		}
		return asBoltValue(Values.value(offsetDateTime));
	}

	@Override
	public Value value(ZonedDateTime zonedDateTime) {
		if (zonedDateTime == null) {
			return NULL_VALUE;
		}
		return asBoltValue(Values.value(zonedDateTime));
	}

	@Override
	public Node node(long id, String elementId, Collection<String> labels, Map<String, Value> properties) {
		return new NodeImpl(id, elementId, labels, MAP_WRAPPER.apply(asDriverMap(properties)));
	}

	@Override
	public Relationship relationship(long id, String elementId, long start, String startElementId, long end,
			String endElementId, String type, Map<String, Value> properties) {
		return new RelationshipImpl(id, elementId, startElementId, endElementId, type,
				MAP_WRAPPER.apply(asDriverMap(properties)));
	}

	@Override
	public Segment segment(Node start, Relationship relationship, Node end) {
		return new SelfContainedSegment((NodeImpl) start, (RelationshipImpl) relationship, (NodeImpl) end);
	}

	@Override
	public Path path(List<Segment> segments, List<Node> nodes, List<Relationship> relationships) {
		var segments0 = segments.stream().map(segment -> (org.neo4j.jdbc.values.Path.Segment) segment).toList();
		var nodes0 = nodes.stream().map(node -> (org.neo4j.jdbc.values.Node) node).toList();
		var relationships0 = relationships.stream()
			.map(relationship -> (org.neo4j.jdbc.values.Relationship) relationship)
			.toList();
		return new PathImpl(segments0, nodes0, relationships0);
	}

	@Override
	public Value isoDuration(long months, long days, long seconds, int nanoseconds) {
		return asBoltValue(Values.isoDuration(months, days, seconds, nanoseconds));
	}

	@Override
	public Value point(int srid, double x, double y) {
		return asBoltValue(Values.point(srid, x, y));
	}

	@Override
	public Value point(int srid, double x, double y, double z) {
		return asBoltValue(Values.point(srid, x, y, z));
	}

	@Override
	public Value value(org.neo4j.bolt.connection.values.Vector vector) {
		return vector(vector.elementType(), vector.elements());
	}

	@Override
	public Value vector(Class<?> elementType, Object elements) {

		Vector vector;
		if (elementType == byte.class) {
			vector = Vector.of((byte[]) elements);
		}
		else if (elementType == short.class) {
			vector = Vector.of((short[]) elements);
		}
		else if (elementType == int.class) {
			vector = Vector.of((int[]) elements);
		}
		else if (elementType == long.class) {
			vector = Vector.of((long[]) elements);
		}
		else if (elementType == float.class) {
			vector = Vector.of((float[]) elements);
		}
		else if (elementType == double.class) {
			vector = Vector.of((double[]) elements);
		}
		else {
			throw new IllegalArgumentException(
					"Element type %s is not a supported element type for vectors".formatted(elementType.getName()));
		}

		return asBoltValue(vector.asValue());
	}

	@Override
	public Value unsupportedType(String name, BoltProtocolVersion minProtocolVersion, Map<String, Value> extra) {
		var message = extra.get("message");
		var messageString = (message != null && message.boltValueType().equals(Type.STRING)) ? message.asString()
				: null;
		return asBoltValue(new UnsupportedType(name, minProtocolVersion.toString(), messageString).asValue());
	}

	@Override
	public Value unsupportedDateTimeValue(DateTimeException e) {
		return asBoltValue(new UnsupportedDateTimeValue(e));
	}

	/**
	 * Treats a map of Bolt values as a map of driver values. All values created by this
	 * factory are driver values, so usually this is just a cast. Only maps containing
	 * values from other sources are copied.
	 * @param map a map of Bolt values
	 * @return a map of driver values
	 */
	@SuppressWarnings("unchecked")
	private static Map<String, org.neo4j.jdbc.values.Value> asDriverMap(Map<String, Value> map) {
		for (var value : map.values()) {
			if (!(value instanceof org.neo4j.jdbc.values.Value)) {
				var result = new HashMap<String, org.neo4j.jdbc.values.Value>(map.size());
				for (var entry : map.entrySet()) {
					result.put(entry.getKey(), Values.value(entry.getValue()));
				}
				return result;
			}
		}
		return (Map<String, org.neo4j.jdbc.values.Value>) (Map<String, ?>) map;
	}

	/**
	 * All values created through {@link Values} implement the Bolt value API. Only custom
	 * implementations of {@link org.neo4j.jdbc.values.Value} are converted.
	 * @param value a driver value
	 * @return the same value as Bolt value
	 */
	static Value asBoltValue(org.neo4j.jdbc.values.Value value) {
		if (value instanceof Value boltValue) {
			return boltValue;
		}
		return (Value) Values.value(value.asObject());
	}

	record SelfContainedSegment(org.neo4j.jdbc.values.Node start, org.neo4j.jdbc.values.Relationship relationship,
			org.neo4j.jdbc.values.Node end)
			implements
				org.neo4j.jdbc.values.Path.Segment,
				org.neo4j.bolt.connection.values.Segment {

		@Override
		public int hashCode() {
			return Objects.hash(this.start, this.relationship, this.end);
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) {
				return true;
			}
			if (other == null || getClass() != other.getClass()) {
				return false;
			}

			var that = (SelfContainedSegment) other;
			return this.start.equals(that.start) && this.end.equals(that.end)
					&& this.relationship.equals(that.relationship);
		}

		@Override
		@SuppressWarnings({ "deprecation", "NullableProblems" })
		public String toString() {
			return String.format("(%s)-[%s:%s]->(%s)", this.start.id(), this.relationship.id(),
					this.relationship.type(), this.end.id());
		}

	}

}
