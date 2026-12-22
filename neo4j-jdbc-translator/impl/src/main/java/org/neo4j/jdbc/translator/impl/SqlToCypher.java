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
package org.neo4j.jdbc.translator.impl;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collector;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jooq.Asterisk;
import org.jooq.Clause;
import org.jooq.CreateTableElementListStep;
import org.jooq.DSLContext;
import org.jooq.DataType;
import org.jooq.DatePart;
import org.jooq.False;
import org.jooq.Field;
import org.jooq.Name;
import org.jooq.Null;
import org.jooq.Param;
import org.jooq.Parser;
import org.jooq.QualifiedAsterisk;
import org.jooq.Query;
import org.jooq.QueryPart;
import org.jooq.Row;
import org.jooq.SQLDialect;
import org.jooq.Select;
import org.jooq.SelectField;
import org.jooq.SelectFieldOrAsterisk;
import org.jooq.SortField;
import org.jooq.Table;
import org.jooq.TableField;
import org.jooq.True;
import org.jooq.VisitListener;
import org.jooq.conf.ParamType;
import org.jooq.impl.DSL;
import org.jooq.impl.ParserException;
import org.jooq.impl.QOM;
import org.jooq.impl.QOM.TableAlias;
import org.jooq.impl.SQLDataType;
import org.jooq.types.DayToSecond;
import org.jooq.types.YearToMonth;
import org.neo4j.cypherdsl.core.AliasedExpression;
import org.neo4j.cypherdsl.core.Case;
import org.neo4j.cypherdsl.core.Condition;
import org.neo4j.cypherdsl.core.Cypher;
import org.neo4j.cypherdsl.core.ExposesCreate;
import org.neo4j.cypherdsl.core.ExposesMatch;
import org.neo4j.cypherdsl.core.ExposesMerge;
import org.neo4j.cypherdsl.core.ExposesRelationships;
import org.neo4j.cypherdsl.core.ExposesReturning;
import org.neo4j.cypherdsl.core.Expression;
import org.neo4j.cypherdsl.core.Finish;
import org.neo4j.cypherdsl.core.IdentifiableElement;
import org.neo4j.cypherdsl.core.ListOperator;
import org.neo4j.cypherdsl.core.Literal;
import org.neo4j.cypherdsl.core.Node;
import org.neo4j.cypherdsl.core.NodeLabel;
import org.neo4j.cypherdsl.core.Parameter;
import org.neo4j.cypherdsl.core.PatternElement;
import org.neo4j.cypherdsl.core.Property;
import org.neo4j.cypherdsl.core.PropertyContainer;
import org.neo4j.cypherdsl.core.Relationship;
import org.neo4j.cypherdsl.core.RelationshipChain;
import org.neo4j.cypherdsl.core.RelationshipPattern;
import org.neo4j.cypherdsl.core.ResultStatement;
import org.neo4j.cypherdsl.core.SortItem;
import org.neo4j.cypherdsl.core.Statement;
import org.neo4j.cypherdsl.core.StatementBuilder;
import org.neo4j.cypherdsl.core.StatementBuilder.OngoingReading;
import org.neo4j.cypherdsl.core.StatementBuilder.OngoingReadingWithWhere;
import org.neo4j.cypherdsl.core.StatementBuilder.OngoingReadingWithoutWhere;
import org.neo4j.cypherdsl.core.SymbolicName;
import org.neo4j.cypherdsl.core.Where;
import org.neo4j.cypherdsl.core.renderer.GeneralizedRenderer;
import org.neo4j.cypherdsl.core.renderer.Renderer;
import org.neo4j.jdbc.translator.spi.Cache;
import org.neo4j.jdbc.translator.spi.Translator;
import org.neo4j.jdbc.translator.spi.View;

/**
 * A jOOQ/Cypher-DSL based SQL to Cypher translator and the default translator for the
 * Neo4j JDBC driver when bundled.
 *
 * @author Lukas Eder
 * @author Michael J. Simons
 * @author Michael Hunger
 */
final class SqlToCypher implements Translator {

	static final Pattern ELEMENT_ID_PATTERN = Pattern.compile("(?i)v\\$(?:(?<prefix>.+?)_)?id");
	static final Pattern LIMIT_STAR_FROM_PATTERN = Pattern.compile("\\((\\d+) \\* FROM\\)");
	static final String ELEMENT_ID_FUNCTION_NAME = "elementId";
	static final String ELEMENT_ID_ALIAS = "v$id";
	static final Pattern PERCENT_OR_UNDERSCORE = Pattern.compile("[%_]");
	static final String PROPERTIES = "properties";
	static final String NODE_NAME_START = "_start";
	static final String NODE_NAME_END = "_end";
	static final String NG_START = "start";
	static final String NG_RELTYPE = "reltype";
	static final String NG_END = "end";
	static final @SuppressWarnings("squid:S1192") Literal<String> LOOKUP_START = Cypher.literalOf("start");
	static final Literal<String> LOOKUP_REL = Cypher.literalOf("rel");
	static final @SuppressWarnings("squid:S1192") Literal<String> LOOKUP_END = Cypher.literalOf("end");

	static {
		Logger.getLogger("org.jooq.Constants").setLevel(Level.WARNING);
		Logger.getLogger("org.neo4j.jdbc.internal.shaded.jooq.Constants").setLevel(Level.WARNING);
		System.setProperty("org.jooq.no-logo", "true");
		System.setProperty("org.jooq.no-tips", "true");
	}

	private static final Map<String, String> FUNCTION_MAPPING = Map.of("strpos", "apoc.text.indexOf");

	/**
	 * Families of dialects that are compatible with PostgreSQL.
	 */
	private static final Set<SQLDialect> POSTGRESQL_DIALECTS = EnumSet.of(SQLDialect.POSTGRES, SQLDialect.YUGABYTEDB);

	/**
	 * Clauses of set operations, used to detect them in subqueries.
	 */
	@SuppressWarnings("removal")
	private static final Set<Clause> SET_OPERATIONS = EnumSet.of(Clause.SELECT_UNION, Clause.SELECT_UNION_ALL,
			Clause.SELECT_INTERSECT, Clause.SELECT_INTERSECT_ALL, Clause.SELECT_EXCEPT, Clause.SELECT_EXCEPT_ALL);

	private static final int STATEMENT_CACHE_SIZE = 64;

	static Translator defaultTranslator() {
		return new SqlToCypher(SqlToCypherConfig.defaultConfig());
	}

	static Translator with(SqlToCypherConfig config) {
		return new SqlToCypher(config);
	}

	private final SqlToCypherConfig config;

	private final Cache<Query, String> cache = Cache.getInstance(STATEMENT_CACHE_SIZE);

	private final Map<String, View> views;

	private volatile DSLContext dslContext;

	private SqlToCypher(SqlToCypherConfig config) {

		this.config = config;
		if (this.config.getViewDefinitions() == null) {
			this.views = Map.of();
		}
		else {
			try {
				this.views = ViewDefinitionReader.of(this.config.getViewDefinitions())
					.read()
					.stream()
					.collect(Collectors.toMap(View::name, Function.identity()));
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}
	}

	DSLContext getDSLContext() {

		var rv = this.dslContext;
		if (rv == null) {
			synchronized (this) {
				rv = this.dslContext;
				if (rv == null) {
					this.dslContext = createDSLContext();
					rv = this.dslContext;
				}
			}
		}
		return rv;
	}

	@Override
	public void flushCache() {
		this.cache.flush();
	}

	@Override
	public int getOrder() {
		return Optional.ofNullable(this.config.getPrecedence()).orElseGet(Translator.super::getOrder);
	}

	@Override
	public Set<View> getViews() {

		return Set.copyOf(this.views.values());
	}

	@Override
	public String translate(String sql, DatabaseMetaData optionalDatabaseMetaData) {

		Query query;
		try {
			DSLContext dsl = getDSLContext();
			Parser parser = dsl.parser();
			query = parse(parser, sql);
			if (query == null && sql != null && sql.trim().startsWith("//")) {
				return Renderer.getRenderer(this.config.getRendererConfig(), GeneralizedRenderer.class)
					.render(Finish.create());
			}
		}
		catch (ParserException pe) {
			throw new IllegalArgumentException(pe);
		}

		if (this.config.isCacheEnabled()) {
			synchronized (this) {
				return this.cache.computeIfAbsent(query, key -> translate0(query, optionalDatabaseMetaData));
			}
		}
		return translate0(query, optionalDatabaseMetaData);
	}

	/**
	 * Parses the statement so that indexed placeholders ({@code ?}) are named after their
	 * position in the statement. JDBC binds them by that position, but the translation
	 * might visit them in a different order (for example, {@code DATEADD(day, ?, ?)}
	 * translates the date before the amount).
	 * <p>
	 * jOOQ does not expose the position of a placeholder after parsing. However, its
	 * parser takes one binding per placeholder, in the order of the placeholders in the
	 * statement, and uses bindings that are fields instead of the placeholders.
	 * Therefore, the statement is parsed twice: first to find out how many placeholders
	 * there are, then with one named parameter per placeholder, which requires the exact
	 * number of placeholders.
	 * <p>
	 * The number of placeholders usually is the number of parameters of the first result.
	 * It is larger, if jOOQ dropped parameters (for example, values of duplicate
	 * columns), and unknown, if jOOQ cannot render the query in its dialect. In both
	 * cases, every question mark is assumed to be a placeholder, which is only wrong if a
	 * question mark is part of a literal, a quoted identifier or a comment.
	 * <p>
	 * Statements mixing named parameters and indexed placeholders are rejected, as are
	 * statements in which the positions of the placeholders cannot be determined.
	 * @param parser the parser to use
	 * @param sql the statement to parse
	 * @return the parsed query
	 */
	private Query parse(Parser parser, String sql) {
		var query = parser.parseQuery(sql);
		var questionMarks = (sql != null) ? (int) sql.chars().filter(c -> c == '?').count() : 0;
		if (query == null || questionMarks == 0) {
			return query;
		}

		var parameters = parametersOf(query);
		if (parameters.isPresent()) {
			var named = parameters.get().stream().anyMatch(p -> p.getParamName() != null);
			var indexed = parameters.get().stream().anyMatch(p -> p.getParamName() == null);
			if (named && indexed) {
				throw new IllegalArgumentException("The statement `" + sql
						+ "` mixes named parameters and indexed placeholders, please use only one kind");
			}
			if (!indexed || questionMarks < 2) {
				// The position of a single placeholder does not matter
				return query;
			}
		}
		else if (sql.contains(getNamedParamPrefix())) {
			// Named parameters cannot be told apart from text using the same prefix
			throw unknownPositions(sql);
		}
		else if (questionMarks < 2) {
			return query;
		}

		var candidates = new LinkedHashSet<Integer>();
		parameters.ifPresent(p -> candidates.add(p.size()));
		candidates.add(questionMarks);
		for (var placeholders : candidates) {
			try {
				return parser.parseQuery(sql, numberedParameters(placeholders));
			}
			catch (RuntimeException ignored) {
				// Not the number of placeholders
			}
		}
		throw unknownPositions(sql);
	}

	private static IllegalArgumentException unknownPositions(String sql) {
		return new IllegalArgumentException("The positions of the placeholders in `" + sql
				+ "` cannot be determined reliably, please use named parameters instead");
	}

	/**
	 * {@return the parameters of the query, empty if jOOQ cannot render the query}
	 * @param query the query
	 */
	private static Optional<Set<Param<?>>> parametersOf(Query query) {
		// The same parameter might be rendered more than once
		Set<Param<?>> parameters = Collections.newSetFromMap(new IdentityHashMap<>());
		try {
			query.getParams().values().stream().filter(p -> !p.isInline()).forEach(parameters::add);
			return Optional.of(parameters);
		}
		catch (RuntimeException ex) {
			return Optional.empty();
		}
	}

	private String getNamedParamPrefix() {
		return Optional.ofNullable(this.config.getParseNamedParamPrefix())
			.filter(Predicate.not(String::isBlank))
			.map(String::trim)
			.orElse(":");
	}

	/**
	 * Creates one named parameter per placeholder. They must not be instances of jOOQ's
	 * {@code Val}, as the parser only takes the value of those, not their name.
	 * Converting a parameter without a type to {@link SQLDataType#OTHER} creates a
	 * parameter that delegates to the original one, which is used by the parser as is and
	 * keeps its name when the parser converts it further, just like a parsed placeholder.
	 * @param count the number of parameters to create
	 * @return the named parameters
	 */
	private static Object[] numberedParameters(int count) {
		return IntStream.rangeClosed(1, count)
			.mapToObj(i -> DSL.val(DSL.param(Integer.toString(i)), SQLDataType.OTHER))
			.toArray();
	}

	private String translate0(Query query, DatabaseMetaData databaseMetaData) {

		return render(ContextAwareStatementBuilder.build(this.config, this.getDSLContext(), databaseMetaData, query,
				this.views));
	}

	@SuppressWarnings("ResultOfMethodCallIgnored")
	private DSLContext createDSLContext() {

		// Deprecated only to inform users that this method is going to be package private
		// at some point.
		@SuppressWarnings("removal")
		var settings = this.config.asSettings();
		Optional.ofNullable(this.config.getParseNamedParamPrefix())
			.filter(Predicate.not(String::isBlank))
			.map(String::trim)
			.ifPresent(settings::withParseNamedParamPrefix);

		var context = DSL.using(this.config.getSqlDialect(), settings);
		context.configuration().set(() -> {
			var tables = new HashMap<String, Query>();

			this.config.getJoinColumnsToTypeMappings().forEach((k, v) -> {
				var tableAndColumnName = k.split("\\.");
				var createTableStep = (CreateTableElementListStep) tables.computeIfAbsent(tableAndColumnName[0],
						DSL::createTable);
				createTableStep.column(DSL.field(tableAndColumnName[1]).comment("type=" + v));
			});

			this.config.getTableToLabelMappings().forEach((k, v) -> {
				var createTableStep = (CreateTableElementListStep) tables.computeIfAbsent(k, DSL::createTable);
				createTableStep.comment("label=" + v);
			});

			return context.meta(tables.values().toArray(Query[]::new));
		});
		return context;
	}

	private String render(Statement statement) {
		return Renderer.getRenderer(this.config.getRendererConfig()).render(statement);
	}

	/**
	 * Identifies a generated name by the element of the query it has been generated for
	 * (compared by identity) and the role of the generated element.
	 *
	 * @param owner the element of the query
	 * @param role the role of the generated element
	 */
	record GeneratedNameKey(Object owner, String role) {

		@Override
		public boolean equals(Object other) {
			return other instanceof GeneratedNameKey key && key.owner == this.owner && key.role.equals(this.role);
		}

		@Override
		public int hashCode() {
			return 31 * System.identityHashCode(this.owner) + this.role.hashCode();
		}

	}

	record JoinDetails(QOM.QualifiedJoin<?, ?> join, QOM.Eq<?> eq) {
		static JoinDetails of(QOM.JoinTable<?, ?> joinTable) {
			QOM.QualifiedJoin<?, ?> join = null;
			if (joinTable instanceof QOM.Join || joinTable instanceof QOM.LeftJoin) {
				join = (QOM.QualifiedJoin<?, ?>) joinTable;
			}
			QOM.Eq<?> eq = (join != null && join.$on() instanceof QOM.Eq<?> $eq) ? $eq : null;

			return new JoinDetails(join, eq);
		}
	}

	static class ContextAwareStatementBuilder {

		/**
		 * Column assignments known in this context.
		 */
		private final Map<Name, Expression> columnsAndValues = new LinkedHashMap<>();

		/**
		 * Key is the column name, value is the number of times a column with the name has
		 * been returned. Used for generating unique names.
		 */
		private final Map<String, AtomicInteger> returnColumns = new HashMap<>();

		private final SqlToCypherConfig config;

		private final DSLContext dslContext;

		private final DatabaseMetaData databaseMetaData;

		private final Map<String, Set<CachedColumn>> columnsCache = new ConcurrentHashMap<>();

		private final ParameterNameGenerator parameterNameGenerator = new ParameterNameGenerator();

		/**
		 * Content of the {@literal FROM} clause, stored in the context to not have it
		 * passed around everywhere. Might be empty and is mutable on purpose.
		 */
		private final List<Table<?>> tables = new ArrayList<>();

		private final Map<SymbolicName, RelationshipPattern> resolvedRelationships = new HashMap<>();

		/**
		 * The tables of all queries enclosing the subquery currently being translated,
		 * innermost first. Empty when not translating a subquery.
		 */
		private final Deque<List<Table<?>>> enclosingTables = new ArrayDeque<>();

		/**
		 * The names bound by all queries enclosing the subquery currently being
		 * translated (tables, relationships, their start and end nodes and aliases), in
		 * lower case and innermost first. Empty when not translating a subquery.
		 */
		private final Deque<Set<String>> enclosingNames = new ArrayDeque<>();

		/**
		 * Names generated in the current scope, by the element they have been generated
		 * for.
		 */
		private final Map<GeneratedNameKey, String> generatedNames = new HashMap<>();

		private final AtomicBoolean useAliasForVColumn = new AtomicBoolean(true);

		/**
		 * Registry mapping jOOQ field expressions to their Cypher WITH and ORDER BY
		 * clause aliases.
		 */
		private final AliasRegistry aliasRegistry = new AliasRegistry();

		/**
		 * Whether the aliases of the {@link #aliasRegistry} are in scope. They are not
		 * while the {@literal WITH} clause defining them is built.
		 */
		private boolean aliasesInScope = true;

		private final Map<String, View> views;

		private final Pattern relationshipPattern;

		static Statement build(SqlToCypherConfig config, DSLContext dslContext, DatabaseMetaData databaseMetaData,
				Query query, Map<String, View> views) {
			var builder = new ContextAwareStatementBuilder(config, dslContext, databaseMetaData, views);
			if (query instanceof Select<?> s) {
				return builder.statement(s);
			}
			else if (query instanceof QOM.Delete<?> d) {
				return builder.statement(d);
			}
			else if (query instanceof QOM.Truncate<?> t) {
				return builder.statement(t);
			}
			else if (query instanceof QOM.Insert<?> t) {
				return builder.statement(t);
			}
			else if (query instanceof QOM.InsertReturning<?> t) {
				return builder.statement(t.$insert(), t.$returning());
			}
			else if (query instanceof QOM.Update<?> u) {
				return builder.statement(u);
			}
			else {
				throw unsupported(query);
			}
		}

		ContextAwareStatementBuilder(SqlToCypherConfig config, DSLContext dslContext, DatabaseMetaData databaseMetaData,
				Map<String, View> views) {
			this.config = config;
			this.dslContext = dslContext;
			this.relationshipPattern = this.config.getRelationshipPattern();
			this.databaseMetaData = databaseMetaData;
			this.views = views;
		}

		private static IllegalArgumentException unsupported(QueryPart p) {
			var typeMsg = (p != null) ? " (Was of type " + p.getClass().getName() + ")" : "";
			return new IllegalArgumentException("Unsupported SQL expression: " + p + typeMsg);
		}

		private static Object[] toPropertyArray(Map<Name, Expression> relProperties) {
			return relProperties.entrySet().stream().flatMap(e -> Stream.of(e.getKey().last(), e.getValue())).toArray();
		}

		private Node nodeWithProperties(Node src, Map<Name, Expression> properties) {
			return src.withProperties(toPropertyArray(properties));
		}

		private static SymbolicName symbolicName(String value) {
			return Cypher.name(value.toLowerCase(Locale.ROOT));
		}

		private static String relationshipTypeName(Field<?> lhsJoinColumn) {
			return Objects.requireNonNull(lhsJoinColumn.getQualifiedName().last()).toUpperCase(Locale.ROOT);
		}

		// This is about useless assignments, which I don't think apply to m1 and m2.
		@SuppressWarnings("squid:S1854")
		private Statement statement(QOM.Delete<?> d) {
			this.tables.clear();
			this.tables.add(d.$from());

			assertCypherBackedViewUsage("Cypher-backed views cannot be deleted from", this.tables.get(0));

			var patternElement = resolveTableOrJoin(this.tables.get(0)).get(0);

			var m1 = Cypher.match(patternElement);
			var m2 = (d.$where() != null) ? m1.where(condition(d.$where())) : (OngoingReadingWithWhere) m1;
			return m2.delete(((PropertyContainer) patternElement).asExpression()).build();
		}

		private Statement statement(QOM.Truncate<?> t) {
			this.tables.clear();
			this.tables.addAll(t.$table());

			for (var table : this.tables) {
				assertCypherBackedViewUsage("Cypher-backed views cannot be deleted from", table);
			}

			// Don't understand why Sonar thinks this is a dead store
			@SuppressWarnings("squid:S1854")
			var pattern = resolveTableOrJoin(this.tables.get(0)).get(0);
			if (pattern instanceof Node node) {
				return Cypher.match(node).detachDelete(node.asExpression()).build();
			}
			else if (pattern instanceof Relationship rel) {
				return Cypher.match(rel).delete(rel).build();
			}
			throw new IllegalArgumentException("Cannot truncate " + t.$table());
		}

		private ResultStatement statement(Select<?> incomingStatement) {
			Select<?> selectStatement;
			boolean forceLimit = false;
			// Assume it's a funny, wrapper checked query
			if (incomingStatement.$from().$first() instanceof TableAlias<?> tableAlias
					&& tableAlias.$table() instanceof QOM.DerivedTable<?> d) {
				forceLimit = incomingStatement.$where() != null;
				selectStatement = d.$arg1();
			}
			else {
				selectStatement = incomingStatement;
			}

			var cbvs = new ArrayList<CbvPointer>();
			this.tables.clear();
			this.tables.addAll(extractQueriedTables(selectStatement, cbvs));

			assertEitherCypherBackedViewsOrTables(this.tables, cbvs);

			// Done lazy as otherwise the property containers won't be resolved
			Supplier<List<Expression>> resultColumnsSupplier = () -> selectStatement.$select()
				.stream()
				.flatMap(this::expression)
				.toList();

			if (limitIsTopNWithAsterisk(selectStatement)) {
				resultColumnsSupplier = () -> List.of(Cypher.asterisk());
			}
			else if (selectStatement.$from().isEmpty()) {

				return Cypher.returning(resultColumnsSupplier.get()).build();
			}

			var reading = cbvs.isEmpty() ? createOngoingReadingFromSources(selectStatement)
					: createOngoingReadingFromViews(selectStatement, cbvs);

			var havingCondition = selectStatement.$having();
			boolean needsWithClause = havingCondition != null || requiresWithForGroupBy(selectStatement);

			OngoingReading effectiveReading = reading;
			if (needsWithClause) {
				var withResult = buildWithClause(reading, selectStatement, havingCondition);
				effectiveReading = withResult.reading();
				resultColumnsSupplier = withResult.returnExpressionsSupplier();
			}

			var projection = selectStatement.$distinct()
					? effectiveReading.returningDistinct(resultColumnsSupplier.get())
					: effectiveReading.returning(resultColumnsSupplier.get());

			registerOrderByProjections(selectStatement);

			var orderedProjection = projection
				.orderBy(selectStatement.$orderBy().stream().map(this::expression).toList());

			return addLimit(forceLimit, selectStatement, orderedProjection).build();
		}

		/**
		 * Fill the alias registry for ORDER BY when not already in WITH scope. This
		 * ensures ORDER BY on SELECT aliases (e.g., ORDER BY cnt where cnt is an
		 * aggregate alias) resolves to the Cypher alias name rather than being treated as
		 * a table property (p.cnt).
		 * @param selectStatement the SELECT statement to inspect
		 */
		private void registerOrderByProjections(Select<?> selectStatement) {
			if (selectStatement.$orderBy().isEmpty()) {
				return;
			}
			for (var sf : selectStatement.$select()) {
				if (sf instanceof QOM.FieldAlias<?> fa) {
					this.aliasRegistry.register(fa, fa.$alias().last());
				}
			}
		}

		/**
		 * Determines whether a GROUP BY clause requires a WITH-based translation because
		 * the grouping fields contain entries not present in the SELECT list. When all
		 * GROUP BY fields also appear in SELECT, Cypher's implicit aggregation produces
		 * the correct result without an intermediate WITH clause.
		 * <p>
		 * Design decision: this method does not validate that every non-aggregated SELECT
		 * expression appears in the GROUP BY list. Queries where non-aggregated SELECT
		 * columns are missing from GROUP BY are silently translated. Cypher's implicit
		 * grouping will group by all non-aggregated columns in the RETURN, which may
		 * differ from the SQL GROUP BY.
		 * @param selectStatement the SELECT statement to inspect
		 * @return true if a WITH clause is needed for correct GROUP BY translation
		 */
		private boolean requiresWithForGroupBy(Select<?> selectStatement) {
			var groupByFields = selectStatement.$groupBy();
			if (groupByFields.isEmpty()) {
				return false;
			}
			var selectFields = selectStatement.$select();
			for (var gf : groupByFields) {
				if (gf instanceof Field<?> groupField && this.aliasRegistry.resolve(groupField) == null
						&& !groupByFieldMatchesAnySelectField(groupField, selectFields)) {
					return true;
				}
			}
			return false;
		}

		private static boolean groupByFieldMatchesAnySelectField(Field<?> groupField,
				List<? extends SelectFieldOrAsterisk> selectFields) {
			Predicate<SelectFieldOrAsterisk> isFieldAndEquivalentToGroupBy = sf -> sf instanceof Field<?>;
			isFieldAndEquivalentToGroupBy = isFieldAndEquivalentToGroupBy
				.and(f -> new FieldEquivalencePredicate().test(groupField, (Field<?>) f));
			return selectFields.stream().anyMatch(isFieldAndEquivalentToGroupBy);
		}

		/**
		 * Builds a WITH clause for GROUP BY translation. The WITH includes all grouping
		 * expressions and all aggregate expressions from the SELECT list, triggering
		 * Cypher's implicit grouping. If a HAVING condition is present, it is applied as
		 * a WHERE after the WITH. The returned supplier provides the final RETURN
		 * expressions that reference the aliases established in the WITH.
		 * @param reading the current reading step to attach the WITH to
		 * @param selectStatement the SELECT statement being translated
		 * @param havingCondition the HAVING condition, or null if absent
		 * @return the WITH clause result containing the reading step and return
		 * expressions
		 */
		private WithClauseResult buildWithClause(OngoingReading reading, Select<?> selectStatement,
				org.jooq.Condition havingCondition) {

			var withExpressions = new ArrayList<IdentifiableElement>();
			var returnExpressions = new ArrayList<Expression>();

			// The aliases are defined by the WITH clause and can only be used after it
			this.aliasesInScope = false;
			try {
				processProjections(selectStatement, withExpressions, returnExpressions);

				var aliasCounter = new AtomicInteger(0);
				processGroupingKeys(selectStatement, withExpressions, aliasCounter);
				processHaving(selectStatement, withExpressions, aliasCounter);
			}
			finally {
				this.aliasesInScope = true;
			}

			var withStep = reading.with(withExpressions);

			OngoingReading afterWith;
			if (havingCondition != null) {
				afterWith = withStep.where(havingCondition(havingCondition));
			}
			else {
				afterWith = withStep;
			}

			return new WithClauseResult(afterWith, () -> returnExpressions);
		}

		/**
		 * Translate each SELECT field and alias it for the WITH clause using the same
		 * name as before (i.e. how it would have been rendered in the Cypher query
		 * without any post-processing and WITH-projecting).
		 * @param selectStatement the statement being worked on
		 * @param withExpressions the list of expressions that need to be WITH projected
		 * @param returnExpressions expressions from the WITH clause that needs to be
		 * passed to RETURN
		 */
		private void processProjections(Select<?> selectStatement, ArrayList<IdentifiableElement> withExpressions,
				ArrayList<Expression> returnExpressions) {
			for (var selectField : selectStatement.$select()) {
				var expressions = expression(selectField).toList();
				for (var expr : expressions) {
					String alias = null;
					if (expr instanceof AliasedExpression aliased) {
						alias = aliased.getAlias();
					}
					else if (!(expr instanceof org.neo4j.cypherdsl.core.Asterisk)) {
						alias = selectField.toString();
						expr = expr.as(alias);
					}
					withExpressions.add((IdentifiableElement) expr);
					returnExpressions.add((alias != null) ? Cypher.name(alias) : expr);
					if (selectField instanceof Field<?> f) {
						this.aliasRegistry.register(f, alias);
					}
				}
			}
		}

		/**
		 * Add GROUP BY fields that are not already in the SELECT.
		 * @param selectStatement the statement being worked on
		 * @param withExpressions the list of expressions that need to be WITH projected
		 * @param aliasCounter shared counter to track generated column identifiers
		 */
		private void processGroupingKeys(Select<?> selectStatement, ArrayList<IdentifiableElement> withExpressions,
				AtomicInteger aliasCounter) {
			var selectFields = selectStatement.$select();
			for (var gf : selectStatement.$groupBy()) {
				if (gf instanceof Field<?> groupField && this.aliasRegistry.resolve(groupField) == null
						&& !groupByFieldMatchesAnySelectField(groupField, selectFields)) {
					var expr = expression(groupField);
					var alias = "__group_col_" + aliasCounter.getAndIncrement();
					withExpressions.add(expr.as(alias));
					this.aliasRegistry.register(groupField, alias);
				}
			}
		}

		/**
		 * Inject HAVING-only aggregates as hidden WITH columns. These are aggregates
		 * referenced in HAVING but not in SELECT — they need to be projected in the WITH
		 * so the post-WITH WHERE can reference them, but they are NOT added to
		 * returnExpressions (excluded from final RETURN).
		 * @param selectStatement the statement being worked on
		 * @param withExpressions the list of expressions that need to be WITH projected
		 * @param aliasCounter shared counter to track generated column identifiers
		 */
		private void processHaving(Select<?> selectStatement, ArrayList<IdentifiableElement> withExpressions,
				AtomicInteger aliasCounter) {
			var havingCondition = selectStatement.$having();
			if (havingCondition == null) {
				return;
			}
			for (var agg : Aggregates.of(havingCondition)) {
				if (this.aliasRegistry.resolve(agg) == null) {
					var expr = expression(agg);
					var alias = "__having_col_" + aliasCounter.getAndIncrement();
					withExpressions.add(expr.as(alias));
					this.aliasRegistry.register(agg, alias);
				}
			}
		}

		/**
		 * Translates a HAVING condition to a Cypher condition that references the aliases
		 * established in the WITH clause. Aggregate expressions and column references in
		 * the HAVING are resolved to their WITH aliases by the unified interception in
		 * {@code expression(Field<?>)} via the active {@code aliasRegistry}.
		 * @param c the jOOQ HAVING condition to translate
		 * @return the equivalent Cypher condition referencing WITH aliases
		 */
		private Condition havingCondition(org.jooq.Condition c) {
			return condition(c);
		}

		// Again, Sonar thinks sql and matcher are uselessly assigned
		@SuppressWarnings("squid:S1854")
		private StatementBuilder.BuildableStatement<ResultStatement> addLimit(boolean force, Select<?> selectStatement,
				StatementBuilder.OngoingMatchAndReturnWithOrder projection) {

			// Apply OFFSET (SKIP) first — Cypher requires SKIP before LIMIT.
			// skip() narrows the type to TerminalExposesLimit, so we branch here:
			// if offset is present, apply skip first then limit on the result;
			// otherwise use the original projection which supports both skip and limit.
			var offset = selectStatement.$offset();
			if (offset != null) {
				var afterSkip = projection.skip(expression(offset));
				return applyLimit(force, selectStatement, afterSkip);
			}
			return applyLimit(force, selectStatement, projection);
		}

		// Neither assigment to `forceLimit` nor `matcher` are useless, thank you sonar.
		@SuppressWarnings({ "squid:S1854" })
		private StatementBuilder.BuildableStatement<ResultStatement> applyLimit(boolean force,
				Select<?> selectStatement, StatementBuilder.TerminalExposesLimit target) {
			if (selectStatement.$limit() instanceof Param<?> param) {
				return target.limit(expression(param));
			}
			var forceLimit = force;
			var matcher = LIMIT_STAR_FROM_PATTERN
				.matcher(Optional.ofNullable(selectStatement.$limit()).map(Object::toString).orElse(""));
			var limit = 1;
			if (matcher.matches()) {
				forceLimit = true;
				limit = Integer.parseInt(matcher.group(1));
			}
			return forceLimit ? target.limit(limit) : target;
		}

		private OngoingReading createOngoingReadingFromViews(Select<?> selectStatement, ArrayList<CbvPointer> cbvs) {
			StatementBuilder.OrderableOngoingReadingAndWithWithoutWhere m1 = null;
			List<IdentifiableElement> previousAliases = new ArrayList<>();
			for (var cbv : cbvs) {
				var view = this.views.get(cbv.viewName());
				var projection = Cypher.mapOf(view.columns()
					.stream()
					.flatMap(column -> Stream.of(column.name(), Cypher.raw(column.propertyName())))
					.toArray());
				previousAliases.add(projection.as(cbv.alias()));
				if (m1 == null) {
					m1 = Cypher.callRawCypher(view.query()).with(previousAliases);
				}
				else {
					m1 = m1.callRawCypher(view.query()).with(previousAliases);
				}
			}
			return (selectStatement.$where() != null)
					? Objects.requireNonNull(m1).where(condition(selectStatement.$where())) : m1;
		}

		private OngoingReading createOngoingReadingFromSources(Select<?> selectStatement) {
			OngoingReading m2;
			OngoingReadingWithoutWhere m1 = Cypher
				.match(getFromClause(selectStatement).stream().flatMap(t -> resolveTableOrJoin(t).stream()).toList());
			m2 = (selectStatement.$where() != null) ? m1.where(condition(selectStatement.$where()))
					: (OngoingReadingWithWhere) m1;
			return m2;
		}

		private static boolean limitIsTopNWithAsterisk(Select<?> selectStatement) {
			// you are drunk, intellij. I did obviously check $limit
			// noinspection DataFlowIssue
			return selectStatement.$limit() != null && DSL.systemName("mul").equals(selectStatement.$limit().$name());
		}

		/**
		 * In a TOP n * query, the parser adds the source table to the LIMIT.
		 * @param selectStatement the incoming select statement
		 * @return a list of tables
		 */
		private static List<? extends Table<?>> getFromClause(Select<?> selectStatement) {
			List<? extends Table<?>> from;
			if (selectStatement.$from().isEmpty() && selectStatement.$limit() != null) {
				if (selectStatement.$select().$first() instanceof TableField<?, ?> tableField) {
					from = List.of(DSL.table(tableField.$name()));
				}
				else if (selectStatement.$select().$first() instanceof QOM.FieldAlias<?> fieldAlias) {
					from = List.of(DSL.table(fieldAlias.$aliased().$name()).as(fieldAlias.$alias()));
				}
				else {
					throw new IllegalStateException("No source table found");
				}
			}
			else if (selectStatement.$from().isEmpty() && selectStatement.$limit() != null
					&& selectStatement.$select().$first() instanceof TableField<?, ?> tableField) {
				from = List.of(DSL.table(tableField.$name()));
			}
			else {
				from = selectStatement.$from();
			}
			return from;
		}

		private static void assertEitherCypherBackedViewsOrTables(List<Table<?>> tables, List<CbvPointer> cbvs) {
			if (!cbvs.isEmpty() && cbvs.size() < tables.size()) {
				throw new IllegalArgumentException("Cypher-backed views cannot be combined with regular tables");
			}
		}

		/**
		 * This will delegate to {@link #unnestFromClause(List, boolean, BiConsumer)}
		 * after loading all Cypher-backed views, so that it can check whether they have
		 * been used in a join-clause.
		 * @param src the source relations
		 * @param cbvs an output parameter collecting pointers to Cypher-backed views
		 * @return all tables queried
		 */
		private List<? extends Table<?>> extractQueriedTables(Select<?> src, List<CbvPointer> cbvs) {
			// Retrieve all Cypher-backed views
			return unnestFromClause(getFromClause(src), false, (table, partOfJoin) -> {
				var p = CbvPointer.of(table);
				if (isCbv(p)) {
					if (partOfJoin) {
						throw new IllegalArgumentException("Cypher-backed views cannot be used with a JOIN clause");
					}
					cbvs.add(p);
				}
			});
		}

		private boolean isCbv(CbvPointer p) {
			// this.views contains all views this translator has loaded. We consult them
			// first, as the chance that any other translator is present, is neglectable
			// in most cases. If there is no result, try toe metadata (if connected), and
			// thus, all other translators (if available)
			return this.views.containsKey(p.viewName()) || loadAllCypherBackedViews().contains(p.viewName());
		}

		// The empty and already stated to be ignored catch block
		@SuppressWarnings("squid:S108")
		private Set<String> loadAllCypherBackedViews() {
			if (this.databaseMetaData == null) {
				return Set.of();
			}
			var allCbvs = new HashSet<String>();
			try (var resultSet = this.databaseMetaData.getTables(null, null, null, new String[] { "CBV" })) {
				while (resultSet.next()) {
					allCbvs.add(resultSet.getString("TABLE_NAME"));
				}
			}
			catch (SQLException ignored) {
			}
			return allCbvs;
		}

		private Statement statement(QOM.Insert<?> insert) {
			return statement(insert, List.of());
		}

		@SuppressWarnings("squid:S1854")
		private Statement statement(QOM.Insert<?> insert, List<? extends SelectFieldOrAsterisk> returning) {
			this.tables.clear();
			this.tables.add(insert.$into());

			assertCypherBackedViewUsage("Cypher-backed views cannot be inserted to", this.tables.get(0));

			var target = this.resolveTableOrJoin(this.tables.get(0)).get(0);

			var hasMergeProperties = !insert.$onConflict().isEmpty();
			var useMerge = insert.$onDuplicateKeyIgnore() || hasMergeProperties;

			if (target instanceof Relationship relationship) {
				if (useMerge) {
					throw new UnsupportedOperationException(
							"`ON DUPLICATE` and `ON CONFLICT` clauses are not supported for inserting relationships");
				}

				return (insert.$values().size() != 1) ? buildUnwindCreateStatement(insert, returning, relationship)
						: buildSingleCreateStatement(insert, returning, relationship);
			}
			else if (target instanceof Node node) {
				return (insert.$values().size() != 1)
						? buildUnwindCreateStatement(insert, returning, node, useMerge, hasMergeProperties)
						: buildSingleCreateStatement(insert, returning, node, useMerge, hasMergeProperties);
			}
			else {
				throw new IllegalArgumentException(
						"Cannot determine insertion target from " + target.getClass().getName());
			}
		}

		@SuppressWarnings("squid:S1854")
		private Statement buildSingleCreateStatement(QOM.Insert<?> insert,
				List<? extends SelectFieldOrAsterisk> returning, Node node, boolean useMerge,
				boolean hasMergeProperties) {
			var row = Objects.requireNonNull(insert.$values().$first());
			var columns = insert.$columns();
			Map<Name, Expression> nodeProperties = new LinkedHashMap<>();
			for (int i = 0; i < columns.size(); ++i) {
				nodeProperties.put(columns.get(i).$name(), expression(row.field(i)));
			}
			if (useMerge) {
				Map<Name, Expression> mergeProperties = hasMergeProperties ? new LinkedHashMap<>() : nodeProperties;
				insert.$onConflict().stream().map(Field::$name).forEach(name -> {
					mergeProperties.put(name, nodeProperties.get(name));
					nodeProperties.remove(name);
				});

				var properties = new ArrayList<Expression>();
				nodeProperties.forEach((k, v) -> properties.add(Cypher.set(node.property(k.last()), v)));

				StatementBuilder.BuildableStatement<?> merge = Cypher.merge(nodeWithProperties(node, mergeProperties));
				if (hasMergeProperties) {
					merge = ((StatementBuilder.ExposesMergeAction) merge).onCreate().set(properties);
				}
				if (!insert.$updateSet().isEmpty()) {
					var updates = new ArrayList<Expression>();
					insert.$updateSet().forEach((c, v) -> {
						synchronized (this) {
							try {
								this.columnsAndValues.putAll(nodeProperties);
								updates
									.add(Cypher.set(node.property(((Field<?>) c).getName()), expression((Field<?>) v)));
							}
							finally {
								nodeProperties.keySet().forEach(this.columnsAndValues::remove);
							}
						}
					});
					merge = ((StatementBuilder.ExposesMergeAction) merge).onMatch().set(updates);
				}
				return addOptionalReturnAndBuild((ExposesReturning & StatementBuilder.BuildableStatement<?>) merge,
						returning);
			}
			return addOptionalReturnAndBuild(Cypher.create(nodeWithProperties(node, nodeProperties)), returning);
		}

		// More complaints about useless assignments, which are just untrue.
		@SuppressWarnings({ "squid:S1854", "squid:S3776" })
		private Statement buildSingleCreateStatement(QOM.Insert<?> insert,
				List<? extends SelectFieldOrAsterisk> returning, Relationship relationship) {

			this.useAliasForVColumn.set(false);
			var row = expression(Objects.requireNonNull(insert.$values().$first()));
			QOM.UnmodifiableList<? extends Field<?>> columns = insert.$columns();

			var used = new HashSet<Name>();

			var lhsProperties = getPropertiesFor(row, columns, relationship.getLeft(), used);
			used.addAll(lhsProperties.keySet());

			var rhsProperties = getPropertiesFor(row, columns, relationship.getRight(), used);
			used.addAll(rhsProperties.keySet());

			var relProperties = getPropertiesFor(row, columns, relationship, used);
			used.addAll(relProperties.keySet());

			Condition leftCondition = Cypher.noCondition();
			Condition rightCondition = Cypher.noCondition();

			var virtualIdColumns = getColumnsOf(toTableName(relationship)).stream()
				.filter(CachedColumn::isGenerated)
				.map(CachedColumn::name)
				.toList();

			var relationshipColumns = getColumnsOf(toTableName(relationship));
			for (int i = 0; i < columns.size(); ++i) {
				var targetColumn = columns.get(i).$name();
				var lastName = targetColumn.last();
				var isVirtualId = virtualIdColumns.contains(lastName);
				if (isVirtualId && isVirtualIdColumnForNode(relationship.getLeft(), lastName)) {
					leftCondition = leftCondition.and(Cypher.elementId(relationship.getLeft()).eq(row[i]));
				}
				else if (isVirtualId && isVirtualIdColumnForNode(relationship.getRight(), lastName)) {
					rightCondition = rightCondition.and(Cypher.elementId(relationship.getRight()).eq(row[i]));
				}
				else if (!(lhsProperties.containsKey(targetColumn) || rhsProperties.containsKey(targetColumn))) {
					UnaryOperator<String> toLower = s -> s.toLowerCase(Locale.ROOT);
					if (relationshipColumns.isEmpty() && (lastName != null && lastName.contains("_"))) {
						var indexOf_ = lastName.indexOf("_");
						var prefix = lastName.substring(0, indexOf_).toLowerCase(Locale.ROOT);
						if (isLabelOfNode(relationship.getLeft(), prefix, toLower)) {
							lhsProperties.put(this.dslContext.parser().parseName(lastName.substring(indexOf_ + 1)),
									row[i]);
						}
						else if (isLabelOfNode(relationship.getRight(), prefix, toLower)) {
							rhsProperties.put(this.dslContext.parser().parseName(lastName.substring(indexOf_ + 1)),
									row[i]);
						}
					}
					else if (relationshipColumns.stream()
						.anyMatch(
								c -> label(relationship.getLeft()).equals(c.scopeTable) && c.name().equals(lastName))) {
						relProperties.remove(targetColumn);
						var property = (Property) expression(columns.get(i));
						lhsProperties.put(this.dslContext.parser().parseName(property.getName()), row[i]);
					}
					else if (relationshipColumns.stream()
						.anyMatch(c -> label(relationship.getRight()).equals(c.scopeTable)
								&& c.name().equals(lastName))) {
						relProperties.remove(targetColumn);
						var property = (Property) expression(columns.get(i));
						rhsProperties.put(this.dslContext.parser().parseName(property.getName()), row[i]);
					}
					else {
						relProperties.putIfAbsent(targetColumn, row[i]);
					}
				}
			}
			this.useAliasForVColumn.compareAndSet(false, true);

			var left = nodeWithProperties(relationship.getLeft(), lhsProperties);
			var right = nodeWithProperties(relationship.getRight(), rhsProperties);

			var newRelationship = left.relationshipTo(right, relationship.getDetails().getTypes().get(0))
				.withProperties(toPropertyArray(relProperties));

			Object ongoingUpdate;
			if (leftCondition != Cypher.noCondition()) {
				ongoingUpdate = Cypher.match(left.where(leftCondition));
			}
			else {
				ongoingUpdate = lhsProperties.isEmpty() ? Cypher.create(left) : Cypher.merge(left);
			}

			if (rightCondition != Cypher.noCondition()) {
				ongoingUpdate = ((ExposesMatch) ongoingUpdate).match(right.where(rightCondition));
			}
			else {
				ongoingUpdate = rhsProperties.isEmpty() ? ((ExposesCreate) ongoingUpdate).create(right)
						: ((ExposesMerge) ongoingUpdate).merge(right);
			}

			return addOptionalReturnAndBuild(((ExposesCreate) ongoingUpdate).create(newRelationship), returning);
		}

		private Map<Name, Expression> getPropertiesFor(Expression[] row, List<? extends Field<?>> targetColumns,
				PatternElement targetElement, Set<Name> used) {

			var columns = getColumnsOf(toTableName(targetElement));
			var targetLabelOrType = (targetElement instanceof Relationship)
					? ((Relationship) targetElement).getDetails().getTypes().get(0) : toTableName(targetElement);
			Map<Name, Expression> targetProperties = new LinkedHashMap<>();
			for (int i = 0; i < targetColumns.size(); ++i) {
				var targetColumn = targetColumns.get(i).$name();
				var columnTargetTable = targetColumns.get(i).$name().first();
				var cachedColumn = columns.stream()
					.filter(c -> c.name().equals(targetColumn.last()) && !c.isGenerated())
					.findFirst();

				boolean unqualified = !targetColumns.get(i).$name().qualified();
				boolean directInsert = !unqualified && targetLabelOrType.equalsIgnoreCase(columnTargetTable);
				if (directInsert) {
					targetProperties.put(targetColumn, row[i]);
				}
				else if (unqualified && cachedColumn.isPresent() && !used.contains(targetColumn)
						&& targetProperties.keySet()
							.stream()
							.map(Name::last)
							.filter(Objects::nonNull)
							.noneMatch(last -> last.equalsIgnoreCase(targetColumn.last()))) {
					targetProperties.put(targetColumn, row[i]);
				}
			}

			return targetProperties;
		}

		private Set<CachedColumn> getColumnsOf(String targetLabel) {
			return this.columnsCache.computeIfAbsent(targetLabel, key -> {
				var value = new LinkedHashSet<CachedColumn>();
				if (this.databaseMetaData != null) {
					try (var rs = this.databaseMetaData.getColumns(null, null, targetLabel, null)) {
						while (rs.next()) {
							value.add(new CachedColumn(rs.getString("COLUMN_NAME"),
									"YES".equalsIgnoreCase(rs.getString("IS_GENERATEDCOLUMN")),
									rs.getString("SCOPE_TABLE")));
						}
					}
					catch (SQLException ex) {
						throw new RuntimeException(ex);
					}
				}
				return value;
			});
		}

		private Statement buildUnwindCreateStatement(QOM.Insert<?> insert,
				List<? extends SelectFieldOrAsterisk> returning, Node node, boolean useMerge,
				boolean hasMergeProperties) {
			if (useMerge && !hasMergeProperties) {
				throw new UnsupportedOperationException(
						"`ON DUPLICATE` and `ON CONFLICT` clauses are not supported when inserting multiple rows without using a property to merge on");
			}

			var columns = insert.$columns();
			var props = Cypher.listOf(insert.$values().stream().map(row -> {
				var result = new HashMap<String, Expression>(columns.size());
				for (int i = 0; i < columns.size(); ++i) {
					result.put(columns.get(i).getName(), expression(row.field(i)));
				}
				return Cypher.literalOf(result);
			}).toList());

			if (useMerge) {

				var symName = Cypher.name(PROPERTIES);
				var mergeProperties = new LinkedHashMap<Name, Expression>();

				insert.$onConflict()
					.forEach(c -> mergeProperties.put(c.$name(),
							Cypher.property(symName, Cypher.literalOf(c.getName()))));

				var properties = new ArrayList<Expression>();
				columns.stream()
					.filter(c -> !mergeProperties.containsKey(c.$name()))
					.forEach(c -> properties
						.add(Cypher.set(node.property(c.getName()), Cypher.property(symName, c.getName()))));

				var updates = new ArrayList<Expression>();
				synchronized (this) {
					try {
						columns.forEach(c -> this.columnsAndValues.put(c.$name(),
								Cypher.property(symName, Cypher.literalOf(c.getName()))));
						insert.$updateSet()
							.forEach((c, v) -> updates
								.add(Cypher.set(node.property(((Field<?>) c).getName()), expression((Field<?>) v))));
					}
					finally {
						columns.forEach(c -> this.columnsAndValues.remove(c.$name()));
					}
				}

				return addOptionalReturnAndBuild(Cypher.unwind(props)
					.as(PROPERTIES)
					.merge(nodeWithProperties(node, mergeProperties))
					.onCreate()
					.set(properties)
					.onMatch()
					.set(updates), returning);
			}

			return addOptionalReturnAndBuild(
					Cypher.unwind(props).as(PROPERTIES).create(node).set(node, Cypher.name(PROPERTIES)), returning);
		}

		@SuppressWarnings({ "squid:S3776", "squid:S1854", "CastCanBeRemovedNarrowingVariableType" })
		private Statement buildUnwindCreateStatement(QOM.Insert<?> insert,
				List<? extends SelectFieldOrAsterisk> returning, Relationship relationship) {

			this.useAliasForVColumn.set(false);
			var columns = insert.$columns();
			var virtualIdColumns = getColumnsOf(toTableName(relationship)).stream()
				.filter(CachedColumn::isGenerated)
				.map(CachedColumn::name)
				.toList();

			var leftMergeProperties = new HashSet<Name>();
			var rightMergeProperties = new HashSet<Name>();

			Condition leftCondition = null;
			Condition rightCondition = null;

			var propertiesName = Cypher.name(PROPERTIES);

			List<Literal<Object>> list = new ArrayList<>();
			for (var values : insert.$values()) {
				var row = expression(values);
				var allPropertiesInRow = new LinkedHashMap<String, Map<String, Expression>>();

				var used = new HashSet<Name>();

				var lhsProperties = getPropertiesFor(row, columns, relationship.getLeft(), used);
				used.addAll(lhsProperties.keySet());

				var rhsProperties = getPropertiesFor(row, columns, relationship.getRight(), used);
				used.addAll(rhsProperties.keySet());

				var relProperties = getPropertiesFor(row, columns, relationship, used);
				used.addAll(relProperties.keySet());

				if (leftMergeProperties.isEmpty()) {
					leftMergeProperties.addAll(lhsProperties.keySet());
				}
				else {
					leftMergeProperties.retainAll(lhsProperties.keySet());
				}
				if (rightMergeProperties.isEmpty()) {
					rightMergeProperties.addAll(rhsProperties.keySet());
				}
				else {
					rightMergeProperties.retainAll(rhsProperties.keySet());
				}

				var relationshipColumns = getColumnsOf(toTableName(relationship));
				var elementId = this.dslContext.parser().parseName("_elementId");
				for (int i = 0; i < columns.size(); ++i) {
					var targetColumn = columns.get(i).$name();
					var isVirtualId = virtualIdColumns.contains(targetColumn.last());
					if (isVirtualId && isVirtualIdColumnForNode(relationship.getLeft(), targetColumn.last())) {
						lhsProperties.put(elementId, row[i]);
						leftCondition = Cypher.elementId(relationship.getLeft())
							.eq(lookupElementIdOf(propertiesName, LOOKUP_START));
					}
					else if (isVirtualId && isVirtualIdColumnForNode(relationship.getRight(), targetColumn.last())) {
						rhsProperties.put(elementId, row[i]);
						rightCondition = Cypher.elementId(relationship.getRight())
							.eq(lookupElementIdOf(propertiesName, LOOKUP_END));
					}
					else if (!(lhsProperties.containsKey(targetColumn) || rhsProperties.containsKey(targetColumn))) {
						if (leftCondition == null && relationshipColumns.stream()
							.anyMatch(c -> label(relationship.getLeft()).equals(c.scopeTable)
									&& c.name().equals(targetColumn.last()))) {
							leftCondition = expression(columns.get(i)).eq(row[i]);
						}
						else if (rightCondition == null && relationshipColumns.stream()
							.anyMatch(c -> label(relationship.getRight()).equals(c.scopeTable)
									&& c.name().equals(targetColumn.last()))) {
							rightCondition = expression(columns.get(i)).eq(row[i]);
						}
						else {
							relProperties.putIfAbsent(targetColumn, row[i]);
						}
					}
				}

				Collector<Map.Entry<Name, Expression>, ?, Map<String, Expression>> mappingCollector = Collectors
					.toMap(e -> e.getKey().last(), Map.Entry::getValue, (x, y) -> {
						throw new IllegalStateException("Duplicate map key");
					}, LinkedHashMap::new);
				allPropertiesInRow.put(LOOKUP_START.getContent(),
						lhsProperties.entrySet().stream().collect(mappingCollector));
				allPropertiesInRow.put(LOOKUP_REL.getContent(),
						relProperties.entrySet().stream().collect(mappingCollector));
				allPropertiesInRow.put(LOOKUP_END.getContent(),
						rhsProperties.entrySet().stream().collect(mappingCollector));

				Literal<Object> apply = Cypher.literalOf(allPropertiesInRow);
				list.add(apply);
			}
			var properties = Cypher.listOf(list);
			this.useAliasForVColumn.compareAndSet(false, true);

			if (leftMergeProperties.isEmpty() && rightMergeProperties.isEmpty() && leftCondition == null
					&& rightCondition == null) {
				return addOptionalReturnAndBuild(Cypher.unwind(properties)
					.as(propertiesName)
					.create(relationship)
					.set(relationship.getLeft(), Cypher.valueAt(propertiesName, LOOKUP_START))
					.set(relationship, Cypher.valueAt(propertiesName, LOOKUP_REL))
					.set(relationship.getRight(), Cypher.valueAt(propertiesName, LOOKUP_END)), returning);
			}
			else {
				Object ongoingStratement = Cypher.unwind(properties).as(propertiesName);

				if (leftCondition != null) {
					ongoingStratement = ((ExposesMatch) ongoingStratement)
						.match(relationship.getLeft().where(leftCondition));
				}
				else if (leftMergeProperties.isEmpty()) {
					ongoingStratement = ((ExposesCreate) ongoingStratement).create(relationship.getLeft());
				}
				else {
					var left = relationship.getLeft()
						.withProperties(leftMergeProperties.stream()
							.flatMap(k -> Stream.of(k.last(),
									Cypher.valueAt(Cypher.valueAt(propertiesName, LOOKUP_START),
											Cypher.literalOf(k.last()))))
							.toArray(Object[]::new));
					ongoingStratement = ((ExposesMerge) ongoingStratement).merge(left);
				}

				if (rightCondition != null) {
					ongoingStratement = ((ExposesMatch) ongoingStratement)
						.match(relationship.getRight().where(rightCondition));
				}
				else if (rightMergeProperties.isEmpty()) {
					ongoingStratement = ((ExposesCreate) ongoingStratement).create(relationship.getRight());
				}
				else {
					var right = relationship.getRight()
						.withProperties(rightMergeProperties.stream()
							.flatMap(k -> Stream.of(k.last(),
									Cypher.valueAt(Cypher.valueAt(propertiesName, LOOKUP_END),
											Cypher.literalOf(k.last()))))
							.toArray(Object[]::new));
					ongoingStratement = ((ExposesMerge) ongoingStratement).merge(right);
				}

				return addOptionalReturnAndBuild(((ExposesCreate) ongoingStratement).create(relationship)
					.set(relationship, Cypher.valueAt(propertiesName, LOOKUP_REL)), returning);
			}
		}

		private static ListOperator lookupElementIdOf(SymbolicName propertiesName, Literal<String> side) {
			return Cypher.valueAt(Cypher.valueAt(propertiesName, side), Cypher.literalOf("_elementId"));
		}

		private <T extends ExposesReturning & StatementBuilder.BuildableStatement<?>> Statement addOptionalReturnAndBuild(
				T exposesReturning, List<? extends SelectFieldOrAsterisk> returning) {
			if (returning == null || returning.isEmpty()) {
				return exposesReturning.build();
			}

			return exposesReturning.returning(returning.stream().flatMap(this::expression).toList()).build();
		}

		private String uniqueColumnName(String s) {
			var cnt = this.returnColumns.computeIfAbsent(s, k -> new AtomicInteger(0))
				.getAndAccumulate(1, Integer::sum);
			return s + ((cnt > 0) ? cnt : "");
		}

		@SuppressWarnings({ "squid:S3776", "squid:S1854" })
		private Statement statement(QOM.Update<?> update) {
			this.tables.clear();
			this.tables.add(update.$table());

			assertCypherBackedViewUsage("Cypher-backed views cannot be updated", this.tables.get(0));

			var updates = new ArrayList<Expression>();

			var patternElement = this.resolveTableOrJoin(this.tables.get(0)).get(0);
			PropertyContainer target;
			if (patternElement instanceof Node n) {
				target = n;
			}
			else if (patternElement instanceof Relationship r) {

				for (var targetElement : new PatternElement[] { r.getLeft(), r, r.getRight() }) {

					var columns = getColumnsOf(toTableName(targetElement)).stream()
						.map(CachedColumn::name)
						.collect(Collectors.toSet());
					var targetLabelOrType = (targetElement instanceof Relationship)
							? ((Relationship) targetElement).getDetails().getTypes().get(0)
							: toTableName(targetElement);

					update.$set().forEach((c, v) -> {
						var name = ((Field<?>) c).getName();
						if (columns.contains(name) || targetLabelOrType.equals(((Field<?>) c).$name().first())) {
							updates.add(((PropertyContainer) targetElement).property(name));
							updates.add(expression((Field<?>) v));
						}
					});
				}
				target = updates.isEmpty() ? r : null;
			}
			else {
				throw unsupported(update);
			}

			if (target != null) {
				update.$set().forEach((c, v) -> {
					updates.add(target.property(((Field<?>) c).getName()));
					updates.add(expression((Field<?>) v));
				});
			}

			StatementBuilder.ExposesSet exposesSet;
			if (update.$where() != null) {
				exposesSet = Cypher.match(patternElement).where(condition(update.$where()));
			}
			else {
				exposesSet = Cypher.match(patternElement);
			}
			return exposesSet.set(updates).build();
		}

		private void assertCypherBackedViewUsage(String s, Table<?> table) {
			if (isCbv(CbvPointer.of(table))) {
				throw new IllegalArgumentException(s);
			}
		}

		@SuppressWarnings("squid:S3776") // Yep, this is complex.
		private Stream<Expression> expression(SelectFieldOrAsterisk t) {

			if (t instanceof SelectField<?> s) {
				var theField = (s instanceof QOM.FieldAlias<?> fa) ? fa.$aliased() : s;
				Expression col;
				if (theField instanceof TableField<?, ?> tf && tf.getTable() == null) {
					col = findTableFieldInTables(tf, true, !(s instanceof QOM.FieldAlias<?>), true);
				}
				else {
					col = expression(s);
				}

				if (s instanceof QOM.FieldAlias<?> fa) {
					col = col.as(fa.$alias().last());
				}

				return Stream.of(col);
			}
			else if (t instanceof Asterisk) {
				var properties = projectAllColumns();
				if (properties.isEmpty()) {
					properties.add(Cypher.asterisk());
				}
				return properties.stream();
			}
			else if (t instanceof QualifiedAsterisk q && resolveTableOrJoin(q.$table()).get(0) instanceof Node node) {

				var properties = new ArrayList<Expression>();
				for (var table : this.tables) {
					if (table instanceof TableAlias<?> tableAlias
							&& tableAlias.getName().equals(q.$table().getName())) {
						properties.addAll(projectAllColumns(List.of(tableAlias)));
						break;
					}
				}
				if (properties.isEmpty()) {
					var symbolicName = node.getSymbolicName().orElseGet(() -> Cypher.name(q.$table().getName()));
					properties.add(symbolicName.project(Cypher.asterisk()).as(symbolicName));
				}
				return properties.stream();
			}
			else {
				throw unsupported(t);
			}
		}

		private List<Expression> projectAllColumns() {
			return projectAllColumns(this.tables);
		}

		private List<Expression> projectAllColumns(List<Table<?>> from) {
			List<Expression> properties = new ArrayList<>();
			if (this.databaseMetaData == null) {
				return properties;
			}
			for (Table<?> table : from) {
				var pc = (PropertyContainer) resolveTableOrJoin(table).get(0);
				var tableName = labelOrType(table);
				if (!(pc instanceof Relationship rel)) {
					properties.addAll(findProperties(tableName, pc));
				}
				else {
					properties.add(makeFk(rel.getLeft()));
					properties.addAll(findProperties(tableName, pc));
					properties.add(makeFk(rel.getRight()));
				}
			}
			return properties;
		}

		private Expression makeFk(Node node) {
			var nodeName = label(node);
			return Cypher.call(ELEMENT_ID_FUNCTION_NAME)
				.withArgs(node.asExpression())
				.asFunction()
				.as(uniqueColumnName("v$" + nodeName.toLowerCase(Locale.ROOT) + "_id"));
		}

		private List<Expression> findProperties(String tableName, PropertyContainer pc) {
			List<Expression> properties = new ArrayList<>();
			if (!this.views.containsKey(tableName)) {
				properties.add(makeId(pc, null));
			}
			for (var column : getColumnsOf(tableName)) {
				if (column.isGenerated()) {
					continue;
				}
				var columnName = column.name();
				var projectedName = columnName;
				var finalContainer = pc;
				if (column.scopeTable() != null && pc instanceof Relationship rel) {
					UnaryOperator<String> toLower = s -> s.toLowerCase(Locale.ROOT);
					if (isLabelOfNode(rel.getLeft(), column.scopeTable(), toLower)) {
						finalContainer = rel.getLeft();
						projectedName = column.unscopedName();
					}
					else if (isLabelOfNode(rel.getRight(), column.scopeTable(), toLower)) {
						finalContainer = rel.getRight();
						projectedName = column.unscopedName();
					}
				}
				properties.add(finalContainer.property(projectedName).as(uniqueColumnName(columnName)));
			}
			return properties;
		}

		private Expression makeId(PropertyContainer pc, String alias) {
			var function = Cypher.call(ELEMENT_ID_FUNCTION_NAME).withArgs(pc.asExpression()).asFunction();
			if (this.useAliasForVColumn.get()) {
				return function.as(uniqueColumnName((alias != null) ? alias : ELEMENT_ID_ALIAS));
			}
			return function;
		}

		private static List<? extends Table<?>> unnestFromClause(List<? extends Table<?>> tables, boolean partOfJoin,
				BiConsumer<Table<?>, Boolean> listener) {
			List<Table<?>> result = new ArrayList<>();
			for (Table<?> table : tables) {
				if (table instanceof QOM.JoinTable<?, ? extends Table<?>> join) {
					result.addAll(unnestFromClause(List.of(join.$table1()), true, listener));
					result.addAll(unnestFromClause(List.of(join.$table2()), true, listener));
				}
				else {
					result.add(table);
					listener.accept(table, partOfJoin);
				}
			}
			return result;
		}

		private Expression expression(SelectField<?> s) {
			if (s instanceof QOM.FieldAlias<?> fa) {
				return expression(fa.$aliased()).as(fa.$alias().last());
			}
			else if (s instanceof Field<?> f) {
				return expression(f);
			}
			else {
				throw unsupported(s);
			}
		}

		private SortItem expression(SortField<?> s) {
			try {
				this.useAliasForVColumn.set(false);

				var direction = s.$sortOrder().name().toUpperCase(Locale.ROOT);

				Field<?> theField = s.$field();
				Expression col = null;
				try {
					col = expression(theField);
				}
				catch (IllegalArgumentException ex) {
					if (theField instanceof TableField<?, ?> tf && tf.getTable() == null) {
						col = findTableFieldInTables(tf, false, false);
					}
					if (s instanceof QOM.FieldAlias<?> fa && col != null) {
						col = col.as(fa.$alias().last());
					}
				}
				return Cypher.sort(col, "DEFAULT".equals(direction) ? SortItem.Direction.UNDEFINED
						: SortItem.Direction.valueOf(direction));
			}
			finally {
				this.useAliasForVColumn.set(true);
			}
		}

		boolean containsMatchingScopedColumn(Set<CachedColumn> columns, BiPredicate<CachedColumn, String> predicate,
				String fieldName) {
			return columns.stream().anyMatch(c -> predicate.test(c, fieldName));
		}

		boolean hasField(Node node, String fieldName) {
			return node.getLabels()
				.stream()
				.map(NodeLabel::getValue)
				.flatMap(t -> this.getColumnsOf(t).stream())
				.anyMatch(c -> c.name().equals(fieldName));
		}

		private Expression findTableFieldInTables(TableField<?, ?> tf, boolean fallbackToFieldName, boolean doAlias) {
			return findTableFieldInTables(tf, fallbackToFieldName, doAlias, false);
		}

		/**
		 * Looks for the table field {@code tf} in the list of {@code tables} for all
		 * those cases in which the table field does not have an associated table with it.
		 * @param tf the table field to reify
		 * @param fallbackToFieldName set to {@literal true} to fall back to the plain
		 * field name
		 * @param doAlias if we can use the field name as alias
		 * @param isProjection is this a projected field (if so, we do try to resolve
		 * relationship columns in a single matching table)
		 * @return the Cypher column that was determined
		 */
		@SuppressWarnings("squid:S3776") // Yep, this is complex.
		private Expression findTableFieldInTables(TableField<?, ?> tf, boolean fallbackToFieldName, boolean doAlias,
				boolean isProjection) {
			Expression col = null;
			var fieldName = tf.getName();
			var alias = fieldName;
			if (this.tables.size() == 1) {
				Table<?> theTable = this.tables.get(0);
				var propertyContainer = (PropertyContainer) resolveTableOrJoin(theTable).get(0);
				if (isElementId(tf)) {
					return makeId(propertyContainer, fieldName);
				}
				if (isFkId(tf) != null && propertyContainer instanceof Relationship rel) {
					if (isVirtualIdColumnForNode(rel.getLeft(), fieldName)) {
						return makeId(rel.getLeft(), fieldName);
					}
					else if (isVirtualIdColumnForNode(rel.getRight(), fieldName)) {
						return makeId(rel.getRight(), fieldName);
					}
				}

				if (isProjection && propertyContainer instanceof Relationship relationship) {
					var relationshipColumns = getColumnsOf(fieldName);
					UnaryOperator<String> toLower = s -> s.toLowerCase(Locale.ROOT);
					if (relationshipColumns.isEmpty() && fieldName.contains("_")) {
						var indexOf_ = fieldName.indexOf("_");
						var prefix = toLower.apply(fieldName.substring(0, indexOf_));
						if (isLabelOfNode(relationship.getLeft(), prefix, toLower)) {
							propertyContainer = relationship.getLeft();
							fieldName = fieldName.substring(indexOf_ + 1);
						}
						else if (isLabelOfNode(relationship.getRight(), prefix, toLower)) {
							propertyContainer = relationship.getRight();
							fieldName = fieldName.substring(indexOf_ + 1);
						}
					}
					else if (containsMatchingScopedColumn(relationshipColumns,
							(c, n) -> label(relationship.getLeft()).equals(c.scopeTable()) && c.name().equals(n),
							fieldName)) {
						propertyContainer = relationship.getLeft();
					}
					else if (containsMatchingScopedColumn(relationshipColumns,
							(c, n) -> label(relationship.getRight()).equals(c.scopeTable()) && c.name().equals(n),
							fieldName)) {
						propertyContainer = relationship.getRight();
					}
				}

				if (!propertyContainer.getSymbolicName().map(SymbolicName::getValue).orElse("").equals(fieldName)) {
					var property = propertyContainer.property(fieldName);
					if (doAlias) {
						col = property.as(alias);
					}
					else {
						col = property;
					}
				}
			}
			else if (this.databaseMetaData != null) {
				var isId = isElementId(tf);
				var prefix = isFkId(tf);
				for (Table<?> table : this.tables) {
					var tableName = labelOrType(table);

					// Figure out virtual columns
					if (isId) {
						var pc = (PropertyContainer) resolveTableOrJoin(table).get(0);
						return makeId(pc, fieldName);
					}
					if (tableName.equalsIgnoreCase(prefix)) {
						var pc = (PropertyContainer) resolveTableOrJoin(table).get(0);
						return makeId(pc, fieldName);
					}

					try (var columns = this.databaseMetaData.getColumns(null, null, tableName, null)) {
						while (columns.next()) {
							var columnName = columns.getString("COLUMN_NAME");
							if (columnName.equals(fieldName)) {
								var pc = (PropertyContainer) resolveTableOrJoin(table).get(0);
								col = pc.property(fieldName);
							}
						}
					}
					catch (SQLException ex) {
						throw new RuntimeException(ex);
					}
				}
			}

			if (col == null && fallbackToFieldName) {
				col = Cypher.name(fieldName);
			}
			if (col instanceof Property property && this.resolvedRelationships
				.get(property.getContainer().getRequiredSymbolicName()) instanceof Relationship rel) {

				var optionalScopedColumn = findInScopedColumns(rel, tf);
				if (optionalScopedColumn.isPresent()) {
					col = optionalScopedColumn.get();
				}
				else if (containsMatchingScopedColumn(getColumnsOf(toTableName(rel)),
						(c, n) -> c.scopeTable() == null && c.name().equals(n), fieldName)) {
					col = rel.property(fieldName);
				}
				else if (hasField(rel.getLeft(), fieldName)) {
					col = rel.getLeft().property(fieldName);
				}
				else if (hasField(rel.getRight(), fieldName)) {
					col = rel.getRight().property(fieldName);
				}
			}
			return col;
		}

		Optional<Expression> findInScopedColumns(PatternElement pe, TableField<?, ?> tf) {
			if (!(pe instanceof Relationship rel)) {
				return Optional.empty();
			}
			var relationshipColumns = getColumnsOf(toTableName(rel));
			var optionalScopedColumn = relationshipColumns.stream()
				.filter(c -> c.name().equals(tf.getName()) && c.scopeTable() != null)
				.findFirst();
			return optionalScopedColumn
				.map(scopedColumn -> (label(rel.getLeft()).equals(scopedColumn.scopeTable()))
						? rel.getLeft().property(scopedColumn.unscopedName())
						: rel.getRight().property(scopedColumn.unscopedName()))
				.map(p -> this.useAliasForVColumn.get() ? p.as(tf.getName()) : p);
		}

		private Expression[] expression(Row row) {
			var result = new Expression[row.size()];
			for (int i = 0; i < row.size(); ++i) {
				result[i] = expression(row.field(i));
			}
			return result;
		}

		private Expression expression(Field<?> f) {
			return expression(f, false);
		}

		@SuppressWarnings({ "NestedIfDepth", "squid:S3776", "squid:S138" })
		private Expression expression(Field<?> f, boolean turnUnknownIntoNames) {

			// Registry interception — resolve fields to WITH aliases when in WITH scope
			if (this.aliasesInScope
					&& (f instanceof TableField<?, ?> || Aggregates.isAggregate(f) || f instanceof QOM.FieldAlias<?>)
					&& !isLocalToSubquery(f)) {
				String alias = this.aliasRegistry.resolve(f);
				if (alias != null) {
					return Cypher.name(alias);
				}
			}

			if (f instanceof Param<?> p) {
				if (p.$inline()) {
					return literalOf(p.getValue());
				}
				else {
					String parameterName;
					if (p.getParamType() == ParamType.INDEXED || p.getParamType() == ParamType.FORCE_INDEXED) {
						parameterName = this.parameterNameGenerator.newIndex();
					}
					else {
						parameterName = this.parameterNameGenerator.newIndex(p.getParamName());
					}

					return (parameterName != null) ? Cypher.parameter(parameterName, p.getValue())
							: Cypher.anonParameter(p.getValue());
				}
			}
			else if (f instanceof TableField<?, ?> tf) {
				Table<?> table = tf.getTable();
				if (table == null) {
					var tableField = findTableFieldInTables(tf, turnUnknownIntoNames, false, true);
					if (tableField == null) {
						throw unsupported(tf);
					}
					return tableField;
				}

				// Check if access to relationships has been qualified. Fields qualified
				// with a table or alias of the current query are resolved against that
				// table, as are fields of the tables of an enclosing query. Table fields
				// of a subquery must not be resolved against the relationships of an
				// enclosing query.
				var local = isLocalToSubquery(tf);
				var boundNames = this.enclosingNames.peek();
				var relationships = (isQualifiedWithTableOfCurrentQuery(tf) || isFromEnclosingQuery(tf))
						? Map.<SymbolicName, RelationshipPattern>of() : this.resolvedRelationships;
				for (var entry : relationships.entrySet()) {
					if (local && boundNames != null
							&& boundNames.contains(entry.getKey().getValue().toLowerCase(Locale.ROOT))) {
						continue;
					}
					if (entry.getValue() instanceof Relationship rel) {
						Predicate<String> labelOrTypePredicate = v -> v.equalsIgnoreCase(table.getName());
						if (rel.getLeft()
							.getLabels()
							.stream()
							.map(NodeLabel::getValue)
							.anyMatch(labelOrTypePredicate)) {
							return rel.getLeft().property(tf.getName());
						}
						else if (rel.getDetails().getTypes().stream().anyMatch(labelOrTypePredicate)) {
							return rel.property(tf.getName());
						}
						else if (rel.getRight()
							.getLabels()
							.stream()
							.map(NodeLabel::getValue)
							.anyMatch(labelOrTypePredicate)) {
							return rel.getRight().property(tf.getName());
						}
					}
				}

				var pe = resolveTableOrJoin(table).get(0);
				if (pe instanceof PropertyContainer pc) {
					var m = ELEMENT_ID_PATTERN.matcher(tf.getName());
					if (m.matches()) {
						var src = pc;
						var prefix = m.group("prefix");
						if (pc instanceof Relationship rel && !"element".equalsIgnoreCase(prefix)) {
							if (label(rel.getLeft()).equalsIgnoreCase(prefix)) {
								src = rel.getLeft();
							}
							else if (label(rel.getRight()).equalsIgnoreCase(prefix)) {
								src = rel.getRight();
							}
						}
						// Not using makeId here as we don't want this aliased in a
						// condition
						return makeId(src, tf.getName());
					}
					return findInScopedColumns(pe, tf).orElseGet(() -> pc.property(tf.getName()));
				}
				throw unsupported(tf);
			}
			else if (f instanceof QOM.Coerce<?> e) {
				// Coercion only changes the type jOOQ assumes for a field, not its value
				return expression(e.$field(), turnUnknownIntoNames);
			}
			else if (f instanceof QOM.Add<?> e) {
				return expression(e.$arg1()).add(expression(e.$arg2()));
			}
			else if (f instanceof QOM.Sub<?> e) {
				return expression(e.$arg1()).subtract(expression(e.$arg2()));
			}
			else if (f instanceof QOM.Mul<?> e) {
				return expression(e.$arg1()).multiply(expression(e.$arg2()));
			}
			else if (f instanceof QOM.Square<?> e) {
				return expression(e.$arg1()).multiply(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Div<?> e) {
				return expression(e.$arg1()).divide(expression(e.$arg2()));
			}
			else if (f instanceof QOM.Neg<?> e) {
				throw unsupported(e);
			}

			// https://neo4j.com/docs/cypher-manual/current/functions/mathematical-numeric/
			else if (f instanceof QOM.Abs<?> e) {
				return Cypher.abs(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Ceil<?> e) {
				return Cypher.ceil(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Floor<?> e) {
				return Cypher.floor(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Round<?> e) {
				if (e.$arg2() == null) {
					return Cypher.round(expression(e.$arg1()));
				}
				else {
					return Cypher.round(expression(e.$arg1()), expression(e.$arg2()));
				}
			}
			else if (f instanceof QOM.Sign e) {
				return Cypher.sign(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Rand) {
				return Cypher.rand();
			}

			// https://neo4j.com/docs/cypher-manual/current/functions/mathematical-logarithmic/
			else if (f instanceof QOM.Euler) {
				return Cypher.e();
			}
			else if (f instanceof QOM.Exp e) {
				return Cypher.exp(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Ln e) {
				return Cypher.log(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Log e) {
				return Cypher.log(expression(e.$arg1())).divide(Cypher.log(expression(e.$arg2())));
			}
			else if (f instanceof QOM.Log10 e) {
				return Cypher.log10(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Sqrt e) {
				return Cypher.sqrt(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Acos e) {
				return Cypher.acos(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Asin e) {
				return Cypher.asin(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Atan e) {
				return Cypher.atan(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Atan2 e) {
				return Cypher.atan2(expression(e.$arg1()), expression(e.$arg2()));
			}
			else if (f instanceof QOM.Cos e) {
				return Cypher.cos(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Cot e) {
				return Cypher.cot(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Degrees e) {
				return Cypher.degrees(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Pi) {
				return Cypher.pi();
			}
			else if (f instanceof QOM.Radians e) {
				return Cypher.radians(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Sin e) {
				return Cypher.sin(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Tan e) {
				return Cypher.tan(expression(e.$arg1()));
			}

			// https://neo4j.com/docs/cypher-manual/current/functions/string/
			else if (f instanceof QOM.CharLength e) {
				return Cypher.size(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Left e) {
				return Cypher.left(expression(e.$arg1()), expression(e.$arg2()));
			}
			else if (f instanceof QOM.Lower e) {
				return Cypher.toLower(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Ltrim e) {
				return Cypher.ltrim(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Replace e) {
				return Cypher.replace(expression(e.$arg1()), expression(e.$arg2()), expression(e.$arg3()));
			}
			else if (f instanceof QOM.Reverse e) {
				return Cypher.reverse(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Right e) {
				return Cypher.right(expression(e.$arg1()), expression(e.$arg2()));
			}
			else if (f instanceof QOM.Rtrim e) {
				return Cypher.rtrim(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Substring e) {
				var length = expression(e.$arg3());
				if (length != Cypher.literalNull()) {
					return Cypher.substring(expression(e.$arg1()), expression(e.$arg2()), length);
				}
				else {
					return Cypher.substring(expression(e.$arg1()), expression(e.$arg2()), null);
				}
			}
			else if (f instanceof QOM.Trim e) {
				if (e.$arg2() != null) {
					throw unsupported(e);
				}
				else {
					return Cypher.trim(expression(e.$arg1()));
				}
			}
			else if (f instanceof QOM.Upper e) {
				return Cypher.toUpper(expression(e.$arg1()));
			}

			// https://neo4j.com/docs/cypher-manual/current/functions/scalar/
			else if (f instanceof QOM.Coalesce<?> e) {
				return Cypher.coalesce(e.$arg1().stream().map(this::expression).toArray(Expression[]::new));
			}
			else if (f instanceof QOM.Nvl<?> e) {
				return Cypher.coalesce(expression(e.$arg1()), expression(e.$arg2()));
			}

			// https://neo4j.com/docs/cypher-manual/current/syntax/expressions/
			else if (f instanceof QOM.Nullif<?> e) {
				return Cypher.caseExpression()
					.when(expression(e.$arg1()).eq(expression(e.$arg2())))
					.then(Cypher.literalNull())
					.elseDefault(expression(e.$arg1()));
			}
			else if (f instanceof QOM.Nvl2<?> e) {
				return Cypher.caseExpression()
					.when(expression(e.$arg1()).isNotNull())
					.then(expression(e.$arg2()))
					.elseDefault(expression(e.$arg3()));
			}
			else if (f instanceof QOM.CaseSimple<?, ?> e) {
				Case c = Cypher.caseExpression(expression(e.$value()));

				for (var w : e.$when()) {
					c = c.when(expression(w.$1())).then(expression(w.$2()));
				}

				if (e.$else() != null) {
					c = ((Case.CaseEnding) c).elseDefault(expression(e.$else()));
				}

				return c;
			}
			else if (f instanceof QOM.CaseSearched<?> e) {
				Case c = Cypher.caseExpression();

				for (var w : e.$when()) {
					c = c.when(condition(w.$1())).then(expression(w.$2()));
				}

				if (e.$else() != null) {
					c = ((Case.CaseEnding) c).elseDefault(expression(e.$else()));
				}

				return c;
			}

			// Others
			else if (f instanceof QOM.Cast<?> e) {
				return cast(e);
			}
			else if (f instanceof True) {
				return Cypher.literalTrue();
			}
			else if (f instanceof False) {
				return Cypher.literalFalse();
			}
			else if (f instanceof QOM.Null || f == null || f instanceof Null) {
				return Cypher.literalNull();
			}
			else if (f instanceof QOM.Function<?> func) {
				return buildFunction(func);
			}
			else if (f instanceof QOM.Excluded<?> excluded
					&& this.columnsAndValues.containsKey(excluded.$field().$name())) {
				return this.columnsAndValues.get(excluded.$field().$name());
			}
			else if (f instanceof QOM.Count c) {
				var field = c.$field();
				Expression exp;
				// See https://github.com/jOOQ/jOOQ/issues/16344
				if (field == null || field instanceof Asterisk || "*".equals(field.toString())) {
					exp = Cypher.asterisk();
				}
				else {
					exp = expression(field, true);
				}
				return c.$distinct() ? Cypher.countDistinct(exp) : Cypher.count(exp);
			}
			else if (f instanceof Asterisk) {
				return Cypher.asterisk();
			}
			else if (f instanceof QOM.Min<?> m) {
				return Cypher.min(expression(m.$field()));
			}
			else if (f instanceof QOM.Max<?> m) {
				return Cypher.max(expression(m.$field()));
			}
			else if (f instanceof QOM.Sum s) {
				return Cypher.sum(expression(s.$field()));
			}
			else if (f instanceof QOM.Avg s) {
				return Cypher.avg(expression(s.$field()));
			}
			else if (f instanceof QOM.StddevSamp s) {
				return Cypher.stDev(expression(s.$field()));
			}
			else if (f instanceof QOM.StddevPop s) {
				return Cypher.stDevP(expression(s.$field()));
			}
			else if (f instanceof QOM.Position p) {
				return Cypher.call(FUNCTION_MAPPING.get("strpos"))
					.withArgs(expression(p.$in()), expression(p.$arg2()))
					.asFunction();
			}
			else if (f instanceof QOM.ArrayGet<?> g && g.$arg1() instanceof TableField<?, ?> tf) {
				return Cypher.valueAt(expression(tf), expression(g.$arg2()));
			}
			// https://neo4j.com/docs/cypher-manual/current/functions/temporal/
			// The SQL standard defines both CURRENT_TIME and CURRENT_TIMESTAMP with time
			// zone
			else if (f instanceof QOM.CurrentDate<?>) {
				return Cypher.date();
			}
			else if (f instanceof QOM.CurrentTime<?>) {
				return Cypher.time();
			}
			else if (f instanceof QOM.CurrentTimestamp<?>) {
				return Cypher.datetime();
			}
			else if (f instanceof QOM.Extract extract) {
				return extract(extract);
			}
			// https://neo4j.com/docs/cypher-manual/current/functions/temporal/format/
			else if (f instanceof QOM.ToChar toChar) {
				return toChar(toChar);
			}
			else if (f instanceof QOM.ToDate toDate) {
				return parseTemporal("date", toDate.$value(), toDate.$formatMask());
			}
			else if (f instanceof QOM.ToTimestamp toTimestamp) {
				// PostgreSQL's TO_TIMESTAMP returns a timestamp with time zone
				return parseTemporal(isPostgreSQL() ? "datetime" : "localdatetime", toTimestamp.$value(),
						toTimestamp.$formatMask());
			}

			// https://neo4j.com/docs/cypher-manual/current/functions/temporal/duration/
			else if (f instanceof QOM.DateAdd<?> dateAdd) {
				return dateAdd(dateAdd);
			}
			else if (f instanceof QOM.TimestampDiff<?> timestampDiff) {
				return Cypher.call("duration.inSeconds")
					.withArgs(expression(timestampDiff.$subtrahend()), expression(timestampDiff.$minuend()))
					.asFunction();
			}

			// https://neo4j.com/docs/cypher-manual/current/subqueries/count/
			else if (f instanceof QOM.ScalarSubquery<?> scalarSubquery) {
				return countSubquery(scalarSubquery.$arg1());
			}
			else if (f instanceof QOM.Concat concat) {
				return concat(concat.$arg1());
			}
			else {
				throw unsupported(f);
			}
		}

		/**
		 * Turns literal values into Cypher literals. SQL temporal literals are parsed by
		 * jOOQ into JDBC types, they are converted into their {@code java.time}
		 * equivalents, intervals into durations.
		 * @param value the literal value to convert
		 * @return a Cypher literal or function call creating the corresponding value
		 */
		private static Expression literalOf(Object value) {
			if (value instanceof java.sql.Date date) {
				return Cypher.literalOf(date.toLocalDate());
			}
			else if (value instanceof java.sql.Time time) {
				return Cypher.literalOf(time.toLocalTime());
			}
			else if (value instanceof java.sql.Timestamp timestamp) {
				return Cypher.literalOf(timestamp.toLocalDateTime());
			}
			else if (value instanceof OffsetDateTime offsetDateTime) {
				return Cypher.literalOf(offsetDateTime.toZonedDateTime());
			}
			else if (value instanceof OffsetTime offsetTime) {
				return Cypher.time(offsetTime.toString());
			}
			else if (value instanceof DayToSecond dayToSecond) {
				return duration(dayToSecond.getSign(), "days", dayToSecond.getDays(), "hours", dayToSecond.getHours(),
						"minutes", dayToSecond.getMinutes(), "seconds", dayToSecond.getSeconds(), "nanoseconds",
						dayToSecond.getNano());
			}
			else if (value instanceof YearToMonth yearToMonth) {
				return duration(yearToMonth.getSign(), "years", yearToMonth.getYears(), "months",
						yearToMonth.getMonths());
			}
			return Cypher.literalOf(value);
		}

		/**
		 * Creates a duration from a map of components, leaving out those that are zero.
		 * @param sign the sign of the duration
		 * @param components pairs of component names and their unsigned values
		 * @return a call to {@code duration()}
		 */
		private static Expression duration(int sign, Object... components) {
			var content = new ArrayList<>();
			for (int i = 0; i < components.length; i += 2) {
				var value = (int) components[i + 1];
				if (value != 0) {
					content.add(components[i]);
					content.add(Cypher.literalOf(sign * value));
				}
			}
			if (content.isEmpty()) {
				content.add("seconds");
				content.add(Cypher.literalOf(0));
			}
			return Cypher.duration(Cypher.mapOf(content.toArray()));
		}

		// No assigment in there is useless, thank you very much SonarQube.
		@SuppressWarnings("squid:S1854")
		private Expression cast(QOM.Cast<?> cast) {
			var dataType = cast.$dataType();
			var value = expression(cast.$field());
			if (dataType.isString()) {
				return Cypher.toString(value);
			}
			else if (dataType.isBoolean()) {
				return Cypher.toBoolean(value);
			}
			else if (dataType.isFloat()) {
				return Cypher.toFloat(value);
			}
			else if (dataType.isInteger()) {
				return Cypher.toInteger(value);
			}
			var temporalValue = temporalCast(dataType, value);
			if (temporalValue == null) {
				throw unsupported(cast);
			}
			return temporalValue;
		}

		private static Expression temporalCast(DataType<?> dataType, Expression value) {
			if (dataType.isDate()) {
				return Cypher.date(value);
			}
			else if (dataType.isTime()) {
				return Cypher.localtime(value);
			}
			else if (dataType.isTimestamp()) {
				return Cypher.localdatetime(value);
			}
			else if (OffsetTime.class.equals(dataType.getType())) {
				return Cypher.time(value);
			}
			else if (OffsetDateTime.class.equals(dataType.getType())) {
				return Cypher.datetime(value);
			}
			else if (dataType.isInterval()) {
				return Cypher.duration(value);
			}
			return null;
		}

		/**
		 * Translates {@code EXTRACT} into access of the corresponding component of a
		 * temporal value, see <a href=
		 * "https://neo4j.com/docs/cypher-manual/current/values-and-types/temporal/#cypher-temporal-accessing-components-temporal-instants">Accessing
		 * components of temporal instants</a>.
		 * @param extract the extract expression
		 * @return the corresponding Cypher expression
		 */
		private Expression extract(QOM.Extract extract) {
			var value = expression(extract.$field());
			return switch (extract.$datePart()) {
				case YEAR -> value.property("year");
				case QUARTER -> value.property("quarter");
				case MONTH -> value.property("month");
				case WEEK -> value.property("week");
				case DAY -> value.property("day");
				case DAY_OF_YEAR -> value.property("ordinalDay");
				case ISO_DAY_OF_WEEK -> value.property("dayOfWeek");
				// SQL counts from Sunday (1) to Saturday (7), Cypher from Monday (1) to
				// Sunday (7)
				case DAY_OF_WEEK -> value.property("dayOfWeek").remainder(Cypher.literalOf(7)).add(Cypher.literalOf(1));
				case HOUR -> value.property("hour");
				case MINUTE -> value.property("minute");
				case SECOND -> isPostgreSQL()
						? value.property("second")
							.add(value.property("nanosecond").divide(Cypher.literalOf(1_000_000_000.0)))
						: value.property("second");
				// PostgreSQL includes the full seconds
				case MILLISECOND -> isPostgreSQL()
						? value.property("second")
							.multiply(Cypher.literalOf(1000))
							.add(value.property("nanosecond").divide(Cypher.literalOf(1_000_000.0)))
						: value.property("millisecond");
				case MICROSECOND -> isPostgreSQL() ? value.property("second")
					.multiply(Cypher.literalOf(1_000_000))
					.add(value.property("microsecond")) : value.property("microsecond");
				case NANOSECOND -> value.property("nanosecond");
				case DECADE -> value.property("year").divide(Cypher.literalOf(10));
				// SQL includes the fraction of a second
				// SQL includes the fraction of a second. Neo4j has epochSeconds only on
				// zoned datetimes, the duration from the epoch works for local datetimes
				// (nominal UTC) and dates (midnight UTC), too
				case EPOCH -> {
					var sinceEpoch = Cypher.call("duration.inSeconds")
						.withArgs(Cypher.datetime(Cypher.literalOf("1970-01-01T00:00:00Z")), value)
						.asFunction();
					yield sinceEpoch.property("seconds")
						.add(sinceEpoch.property("nanosecondsOfSecond").divide(Cypher.literalOf(1_000_000_000.0)));
				}
				case TIMEZONE -> value.property("offsetSeconds");
				case TIMEZONE_HOUR -> value.property("offsetSeconds").divide(Cypher.literalOf(3600));
				case TIMEZONE_MINUTE ->
					value.property("offsetSeconds").remainder(Cypher.literalOf(3600)).divide(Cypher.literalOf(60));
				// Neo4j has no accessors for millennium or century, and computing
				// them from the year differs between SQL databases
				default -> throw new IllegalStateException(
						"Unsupported value for date/time extraction: " + extract.$datePart());
			};
		}

		/**
		 * Translates {@code TO_CHAR} with a format model into Cypher's {@code format()}
		 * function (Cypher 25 only). Without a format model, the value is converted with
		 * {@code toString()}, numeric format models are not supported.
		 * @param toChar the {@code TO_CHAR} expression
		 * @return the corresponding Cypher expression
		 */
		private Expression toChar(QOM.ToChar toChar) {
			var formatMask = toChar.$formatMask();
			if (formatMask == null) {
				return Cypher.toString(expression(toChar.$value()));
			}
			if (toChar.$value().getDataType().isNumeric()) {
				throw unsupported(toChar);
			}
			var value = expression(toChar.$value());
			if (formatMask instanceof Param<?> p && p.$inline() && p.getValue() instanceof String formatModel) {
				var pattern = FormatModels.toFormatPattern(formatModel, this.config.getSqlDialect());
				var formatted = Cypher.call("format").withArgs(value, Cypher.literalOf(pattern.value())).asFunction();
				return switch (pattern.textCase()) {
					case AS_IS -> formatted;
					case UPPER -> Cypher.toUpper(formatted);
					case LOWER -> Cypher.toLower(formatted);
				};
			}
			return Cypher.call("format").withArgs(value, expression(formatMask)).asFunction();
		}

		/**
		 * Translates {@code TO_DATE} and {@code TO_TIMESTAMP} into the corresponding
		 * Cypher temporal function, parsing the value with a pattern.
		 * @param functionName the Cypher function to call
		 * @param value the value to parse
		 * @param formatMask the format model, may be {@literal null}
		 * @return the corresponding Cypher expression
		 */
		private Expression parseTemporal(String functionName, Field<String> value, Field<String> formatMask) {
			var call = Cypher.call(functionName);
			return ((formatMask != null) ? call.withArgs(expression(value), formatPattern(formatMask))
					: call.withArgs(expression(value)))
				.asFunction();
		}

		/**
		 * Literal SQL format models are converted into patterns understood by Neo4j, all
		 * other expressions are passed on as is.
		 * @param formatMask the format model
		 * @return a pattern to be used with Neo4j
		 */
		private Expression formatPattern(Field<String> formatMask) {
			if (formatMask instanceof Param<?> p && p.$inline() && p.getValue() instanceof String formatModel) {
				return Cypher
					.literalOf(FormatModels.toDateTimeFormatterPattern(formatModel, this.config.getSqlDialect()));
			}
			return expression(formatMask);
		}

		// No assigment in there is useless, thank you very much SonarQube.
		@SuppressWarnings("squid:S1854")
		private Expression dateAdd(QOM.DateAdd<?> dateAdd) {
			var date = expression(dateAdd.$date());
			var interval = dateAdd.$interval();
			var datePart = dateAdd.$datePart();
			if (datePart == null && interval.getDataType().isInterval()) {
				return date.add(expression(interval));
			}
			var amount = expression(interval);
			// Neo4j durations have no quarters
			if (datePart == DatePart.QUARTER) {
				return date.add(Cypher.duration(Cypher.mapOf("months", amount.multiply(Cypher.literalOf(3)))));
			}
			var component = switch ((datePart != null) ? datePart : DatePart.DAY) {
				case YEAR -> "years";
				case MONTH -> "months";
				case WEEK -> "weeks";
				case DAY -> "days";
				case HOUR -> "hours";
				case MINUTE -> "minutes";
				case SECOND -> "seconds";
				case MILLISECOND -> "milliseconds";
				case MICROSECOND -> "microseconds";
				case NANOSECOND -> "nanoseconds";
				default -> throw unsupported(dateAdd);
			};
			return date.add(Cypher.duration(Cypher.mapOf(component, amount)));
		}

		/**
		 * Translates a correlated or uncorrelated {@code EXISTS} subquery into a Cypher
		 * {@code EXISTS {}} subquery expression.
		 * @param select the subquery
		 * @return an existential subquery
		 */
		private Condition existentialSubquery(Select<?> select) {
			// An aggregate without GROUP BY always produces a row, so the pattern alone
			// would not reflect the semantics of the subquery. As aggregates can be
			// nested
			// in arbitrary expressions, only projections that cannot contain one are
			// supported
			if (!select.$select()
				.stream()
				.map(ContextAwareStatementBuilder::unwrapAlias)
				.allMatch(ContextAwareStatementBuilder::cannotContainAggregates)) {
				throw unsupported(select);
			}
			return inSubqueryScope(select, (sources, where) -> {
				if (sources.size() == 1) {
					var patterns = sources.get(0);
					return (where != null) ? Cypher.exists(patterns, Where.from(where)) : Cypher.exists(patterns);
				}
				return Cypher.exists(matchEachSource(sources, where));
			});
		}

		/**
		 * Translates a scalar subquery that does nothing else but counting rows (via
		 * {@code count(*)} or {@code count(column)}) into a Cypher {@code COUNT {}}
		 * subquery expression.
		 * @param select the subquery
		 * @return a count subquery
		 */
		@SuppressWarnings("squid:S3776") // Yep, this is complex.
		private Expression countSubquery(Select<?> select) {
			var selectList = select.$select();
			var projected = (selectList.size() == 1) ? unwrapAlias(selectList.get(0)) : null;
			// A windowed count is computed per row and not for the subquery as a whole
			if (!(projected instanceof QOM.Count count) || count.$distinct() || isWindowed(count)) {
				throw unsupported(select);
			}

			var field = count.$field();
			var countsRows = field instanceof Asterisk || "*".equals(field.toString())
					|| field instanceof Param<?> p && p.$inline() && p.getValue() != null;
			var filter = count.$filterWhere();
			return inSubqueryScope(select, (sources, where) -> {
				var condition = where;
				// count(...) FILTER (WHERE ...) only counts the rows matching the filter
				if (filter != null) {
					var filterCondition = condition(filter);
					condition = (condition != null) ? condition.and(filterCondition) : filterCondition;
				}
				if (!countsRows) {
					var isNotNull = condition(field.isNotNull());
					condition = (condition != null) ? condition.and(isNotNull) : isNotNull;
				}
				if (sources.size() == 1) {
					return Cypher.count(sources.get(0), (condition != null) ? Where.from(condition) : null);
				}
				return Cypher.count(matchEachSource(sources, condition));
			});
		}

		/**
		 * Matches each source of a subquery in a separate {@code MATCH} clause. In a
		 * single {@code MATCH} clause, Cypher does not bind the same relationship more
		 * than once, while the sources of a SQL query are independent of each other.
		 * @param sources the pattern elements of each source
		 * @param where the condition of the subquery, may be {@literal null}
		 * @return a statement to be used as subquery
		 */
		private static Statement matchEachSource(List<List<PatternElement>> sources, Condition where) {
			var reading = Cypher.match(sources.get(0));
			for (var source : sources.subList(1, sources.size())) {
				reading = reading.match(source);
			}
			return ((where != null) ? reading.where(where) : reading).returning(Cypher.literalOf(1)).build();
		}

		/**
		 * Resolves the tables of a subquery and its {@code WHERE} clause in a new scope,
		 * so that unqualified columns are resolved against the tables of the subquery,
		 * while qualified columns of the outer query can still be referenced.
		 * @param select the subquery
		 * @param builder the builder of the final subquery expression, will be called
		 * inside the scope of the subquery
		 * @param <T> the type of the subquery expression
		 * @return the subquery expression
		 */
		private <T> T inSubqueryScope(Select<?> select, BiFunction<List<List<PatternElement>>, Condition, T> builder) {
			if (select.$from().isEmpty() || !select.$groupBy().isEmpty() || select.$having() != null
					|| select.$limit() != null || select.$offset() != null || !select.$window().isEmpty()
					|| select.$qualify() != null || select.$with() != null || isCombined(select)) {
				throw unsupported(select);
			}

			// Outer joins would require optional matches
			select.$from().forEach(this::requireInnerJoins);

			var subqueryTables = unnestFromClause(select.$from(), false, (table, partOfJoin) -> {
				if (isCbv(CbvPointer.of(table))) {
					throw new IllegalArgumentException("Cypher-backed views cannot be used in subqueries");
				}
			});
			var tableNames = Stream.concat(this.tables.stream(), this.enclosingTables.stream().flatMap(List::stream))
				.map(SqlToCypher.ContextAwareStatementBuilder::nameInScope)
				.collect(Collectors.toSet());
			var boundNames = boundNames(tableNames);
			for (var table : subqueryTables) {
				var name = nameInScope(table);
				if (tableNames.contains(name)) {
					throw new IllegalArgumentException("Table " + table
							+ " in subquery shadows a table of the outer query, please use distinct aliases");
				}
				if (boundNames.contains(name)) {
					throw new IllegalArgumentException("Table " + table
							+ " in subquery shadows a relationship or an alias of the outer query, please use distinct aliases");
				}
			}

			var outerTables = new ArrayList<>(this.tables);
			var outerRelationships = new HashMap<>(this.resolvedRelationships);
			var outerGeneratedNames = new HashMap<>(this.generatedNames);
			this.enclosingTables.push(outerTables);
			this.enclosingNames.push(boundNames);
			var aliasVirtualColumns = this.useAliasForVColumn.get();
			try {
				this.tables.clear();
				this.tables.addAll(subqueryTables);
				var sources = select.$from().stream().map(this::resolveTableOrJoin).toList();
				var where = (select.$where() != null) ? condition(select.$where()) : null;
				return builder.apply(sources, where);
			}
			finally {
				this.useAliasForVColumn.set(aliasVirtualColumns);
				this.enclosingNames.pop();
				this.enclosingTables.pop();
				this.tables.clear();
				this.tables.addAll(outerTables);
				this.resolvedRelationships.clear();
				this.resolvedRelationships.putAll(outerRelationships);
				this.generatedNames.clear();
				this.generatedNames.putAll(outerGeneratedNames);
			}
		}

		/**
		 * Collects all names that are bound in the current scope: the tables of the
		 * current and all enclosing queries, the relationships and their start and end
		 * nodes, and the aliases of the current query.
		 * @param tableNames the names of all tables in scope
		 * @return the names bound in the current scope, in lower case
		 */
		private Set<String> boundNames(Set<String> tableNames) {
			var result = new HashSet<>(tableNames);
			var enclosing = this.enclosingNames.peek();
			if (enclosing != null) {
				result.addAll(enclosing);
			}
			this.resolvedRelationships.forEach((name, pattern) -> {
				result.add(name.getValue().toLowerCase(Locale.ROOT));
				if (pattern instanceof Relationship relationship) {
					Stream.of(relationship.getLeft(), relationship.getRight())
						.flatMap(node -> node.getSymbolicName().stream())
						.forEach(node -> result.add(node.getValue().toLowerCase(Locale.ROOT)));
				}
			});
			// Aliases are reserved even while the WITH clause defining them is built:
			// they
			// are not in scope for Neo4j yet, but Cypher-DSL already treats them as
			// defined
			// and would render a node of the subquery with the same name without its
			// label
			this.aliasRegistry.aliases().forEach(alias -> result.add(alias.toLowerCase(Locale.ROOT)));
			return Set.copyOf(result);
		}

		/**
		 * Creates a name for a generated element, such as a relationship named after its
		 * type or the start and end node of a relationship table. The name must not be
		 * the name of a table of the current query, unless that table is the element
		 * itself (an unaliased relationship table), and not a name that has been
		 * generated for another element in the current scope. Inside a subquery, the name
		 * must also not be one that is already bound by an enclosing query, as Cypher
		 * would then refer to the element of the enclosing query. The same element always
		 * gets the same name.
		 * @param owner the element of the query the name is generated for
		 * @param role the role of the generated element for the owner
		 * @param name the name to use if it is not bound
		 * @param element the table that is the generated element itself, may be
		 * {@literal null}
		 * @return a name that is not bound
		 */
		private String unboundName(Object owner, String role, String name, Table<?> element) {
			var key = new GeneratedNameKey(owner, role);
			var generatedName = this.generatedNames.get(key);
			if (generatedName != null) {
				return generatedName;
			}

			var boundNames = new HashSet<String>();
			this.tables.stream()
				.filter(table -> element == null || table != element)
				.map(ContextAwareStatementBuilder::nameInScope)
				.forEach(boundNames::add);
			var enclosing = this.enclosingNames.peek();
			if (enclosing != null) {
				boundNames.addAll(enclosing);
			}
			this.generatedNames.values().forEach(n -> boundNames.add(n.toLowerCase(Locale.ROOT)));
			var result = name;
			var counter = 1;
			while (boundNames.contains(result.toLowerCase(Locale.ROOT))) {
				result = name + "_" + (++counter);
			}
			this.generatedNames.put(key, result);
			return result;
		}

		/**
		 * Checks whether a select is combined with other selects ({@code UNION},
		 * {@code INTERSECT} or {@code EXCEPT}), of which jOOQ only exposes the first one.
		 * The clauses visited while rendering the select are the only way to find out.
		 * Selects that cannot be rendered are treated as combined.
		 * @param select the select to check
		 * @return {@literal true} if the select is combined with other selects
		 */
		@SuppressWarnings("removal")
		private boolean isCombined(Select<?> select) {
			var combined = new AtomicBoolean(false);
			var configuration = this.dslContext.configuration().deriveAppending(VisitListener.onVisitStart(context -> {
				if (SET_OPERATIONS.contains(context.clause())) {
					combined.set(true);
				}
			}));
			try {
				configuration.dsl().render(select);
			}
			catch (RuntimeException ex) {
				return true;
			}
			return combined.get();
		}

		private void requireInnerJoins(Table<?> table) {
			var unaliased = (table instanceof TableAlias<?> ta) ? ta.$aliased() : table;
			if (unaliased instanceof QOM.DerivedTable<?>) {
				throw unsupported(unaliased);
			}
			if (unaliased instanceof QOM.JoinTable<?, ?> join) {
				if (!(join instanceof QOM.Join || join instanceof QOM.NaturalJoin)) {
					throw unsupported(join);
				}
				requireInnerJoins(join.$table1());
				requireInnerJoins(join.$table2());
			}
		}

		private static String nameInScope(Table<?> table) {
			var name = (table instanceof TableAlias<?> ta && !ta.$alias().empty()) ? ta.$alias().last()
					: table.getName();
			return Objects.requireNonNull(name).toLowerCase(Locale.ROOT);
		}

		/**
		 * Checks whether a field belongs to one of the tables of the subquery currently
		 * being translated. Such a field must not be resolved against the aliases of the
		 * enclosing query.
		 * @param field the field to check
		 * @return {@literal true} if a subquery is being translated and the field belongs
		 * to one of its tables
		 */
		private boolean isLocalToSubquery(Field<?> field) {
			if (this.enclosingTables.isEmpty() || !(field instanceof TableField<?, ?> tableField)) {
				return false;
			}
			var table = tableField.getTable();
			if (table == null || table.getName() == null) {
				return true;
			}
			var name = table.getName().toLowerCase(Locale.ROOT);
			return Stream
				.concat(this.tables.stream(),
						this.enclosingTables.stream().limit(this.enclosingTables.size() - 1L).flatMap(List::stream))
				.anyMatch(t -> nameInScope(t).equals(name) || name.equalsIgnoreCase(t.getName()));
		}

		private static boolean cannotContainAggregates(SelectFieldOrAsterisk field) {
			return field instanceof Asterisk || field instanceof QualifiedAsterisk || field instanceof Param<?>
					|| field instanceof TableField<?, ?>;
		}

		/**
		 * Checks whether a field is qualified with a table of a query enclosing the
		 * subquery currently being translated.
		 * @param field the field to check
		 * @return {@literal true} if a subquery is being translated and the field belongs
		 * to a table of an enclosing query
		 */
		private boolean isFromEnclosingQuery(TableField<?, ?> field) {
			var table = field.getTable();
			if (this.enclosingTables.isEmpty() || table == null || table.getName() == null
					|| isLocalToSubquery(field)) {
				return false;
			}
			var name = table.getName().toLowerCase(Locale.ROOT);
			return this.enclosingTables.stream()
				.flatMap(List::stream)
				.anyMatch(t -> nameInScope(t).equals(name) || name.equalsIgnoreCase(t.getName()));
		}

		private boolean isQualifiedWithTableOfCurrentQuery(TableField<?, ?> field) {
			var table = field.getTable();
			if (table == null || table.getName() == null) {
				return false;
			}
			var name = table.getName().toLowerCase(Locale.ROOT);
			return this.tables.stream().anyMatch(t -> nameInScope(t).equals(name));
		}

		private boolean isPostgreSQL() {
			return POSTGRESQL_DIALECTS.contains(this.config.getSqlDialect().family());
		}

		private static boolean isWindowed(Field<?> field) {
			return field instanceof QOM.WindowFunction<?> windowFunction
					&& (windowFunction.$windowSpecification() != null || windowFunction.$windowDefinition() != null);
		}

		private static SelectFieldOrAsterisk unwrapAlias(SelectFieldOrAsterisk field) {
			return (field instanceof QOM.FieldAlias<?> fa) ? fa.$aliased() : field;
		}

		private Expression concat(@SuppressWarnings("squid:S1452") List<? extends Field<?>> args) {
			var first = args.get(0);
			if (args.size() == 1) {
				return expression(first);
			}
			return Cypher.concat(expression(first), concat(args.subList(1, args.size())));
		}

		private Expression buildFunction(QOM.Function<?> func) {
			@SuppressWarnings("squid:S1854")
			Function<Field<?>, Expression> asExpression = v -> expression(v, true);
			return Cypher.call(FUNCTION_MAPPING.getOrDefault(func.getName().toLowerCase(Locale.ROOT), func.getName()))
				.withArgs(func.$args().stream().map(asExpression).toArray(Expression[]::new))
				.asFunction();
		}

		@SuppressWarnings("squid:S3776") // Yep, this is complex.
		private <T> Condition condition(org.jooq.Condition c) {
			try {
				this.useAliasForVColumn.set(false);
				if (c instanceof QOM.And a) {
					return condition(a.$arg1()).and(condition(a.$arg2()));
				}
				else if (c instanceof QOM.Or o) {
					return condition(o.$arg1()).or(condition(o.$arg2()));
				}
				else if (c instanceof QOM.Xor o) {
					return condition(o.$arg1()).xor(condition(o.$arg2()));
				}
				else if (c instanceof QOM.Not o) {
					return condition(o.$arg1()).not();
				}
				else if (c instanceof QOM.Eq<?> e) {
					return expression(e.$arg1()).eq(expression(e.$arg2()));
				}
				else if (c instanceof QOM.Gt<?> e) {
					return expression(e.$arg1()).gt(expression(e.$arg2()));
				}
				else if (c instanceof QOM.Ge<?> e) {
					return expression(e.$arg1()).gte(expression(e.$arg2()));
				}
				else if (c instanceof QOM.Lt<?> e) {
					return expression(e.$arg1()).lt(expression(e.$arg2()));
				}
				else if (c instanceof QOM.Le<?> e) {
					return expression(e.$arg1()).lte(expression(e.$arg2()));
				}
				else if (c instanceof QOM.Between<?> e) {
					if (e.$symmetric()) {
						@SuppressWarnings("unchecked")
						QOM.Between<T> t = (QOM.Between<T>) e;
						return condition(t.$symmetric(false))
							.or(condition(t.$symmetric(false).$arg2(t.$arg3()).$arg3(t.$arg2())));
					}
					else {
						return expression(e.$arg2()).lte(expression(e.$arg1()))
							.and(expression(e.$arg1()).lte(expression(e.$arg3())));
					}
				}
				else if (c instanceof QOM.Ne<?> e) {
					return expression(e.$arg1()).ne(expression(e.$arg2()));
				}
				else if (c instanceof QOM.IsNull e) {
					return expression(e.$arg1()).isNull();
				}
				else if (c instanceof QOM.IsNotNull e) {
					return expression(e.$arg1()).isNotNull();
				}
				else if (c instanceof QOM.RowEq<?> e) {
					Condition result = null;

					for (int i = 0; i < e.$arg1().size(); i++) {
						Condition r = expression(e.$arg1().field(i)).eq(expression(e.$arg2().field(i)));
						result = (result != null) ? result.and(r) : r;
					}

					return result;
				}
				else if (c instanceof QOM.RowNe<?> e) {
					Condition result = null;

					for (int i = 0; i < e.$arg1().size(); i++) {
						Condition r = expression(e.$arg1().field(i)).ne(expression(e.$arg2().field(i)));
						result = (result != null) ? result.and(r) : r;
					}

					return result;
				}
				else if (c instanceof QOM.RowGt<?> e) {
					return rowCondition(e.$arg1(), e.$arg2(), Expression::gt, Expression::gt);
				}
				else if (c instanceof QOM.RowGe<?> e) {
					return rowCondition(e.$arg1(), e.$arg2(), Expression::gt, Expression::gte);
				}
				else if (c instanceof QOM.RowLt<?> e) {
					return rowCondition(e.$arg1(), e.$arg2(), Expression::lt, Expression::lt);
				}
				else if (c instanceof QOM.RowLe<?> e) {
					return rowCondition(e.$arg1(), e.$arg2(), Expression::lt, Expression::lte);
				}
				else if (c instanceof QOM.RowIsNull e) {
					return e.$arg1()
						.$fields()
						.stream()
						.map(f -> expression(f).isNull())
						.reduce(Condition::and)
						.orElseThrow();
				}
				else if (c instanceof QOM.RowIsNotNull e) {
					return e.$arg1()
						.$fields()
						.stream()
						.map(f -> expression(f).isNotNull())
						.reduce(Condition::and)
						.orElseThrow();
				}
				else if (c instanceof QOM.Like like) {
					return like(like);
				}
				else if (c instanceof QOM.FieldCondition fc && fc.$field() instanceof Param<Boolean> param) {
					return (Boolean.TRUE.equals(param.getValue()) ? Cypher.literalTrue() : Cypher.literalFalse())
						.asCondition();
				}
				else if (c instanceof QOM.InList<?> il) {
					var searchList = il.$list().stream().map(this::expression).toList();
					return expression(il.$field())
						.in(((searchList.size() == 1) && (searchList.get(0) instanceof Parameter<?> parameter))
								? parameter : Cypher.listOf(searchList));
				}
				else if (c instanceof QOM.Contains<?> contains) {
					return Cypher.contains(expression(contains.$arg1()), expression(contains.$arg2()));
				}
				else if (c instanceof QOM.Exists exists) {
					return existentialSubquery(exists.$query());
				}
				else {
					throw unsupported(c);
				}
			}
			finally {
				this.useAliasForVColumn.set(true);
			}
		}

		private Condition like(QOM.Like like) {
			Expression rhs;
			Expression lhs = expression(like.$arg1());
			if (like.$arg2() instanceof Param<?> p && p.$inline() && p.getValue() instanceof String s) {
				var sw = s.startsWith("%");
				var ew = s.endsWith("%");
				var length = s.length();
				var cnt = new LongSupplier() {
					Long value;

					@Override
					public long getAsLong() {
						if (this.value == null) {
							this.value = PERCENT_OR_UNDERSCORE.matcher(s).results().count();
						}
						return this.value;
					}
				};
				if (sw && ew && length > 2 && cnt.getAsLong() == 2) {
					return lhs.contains(Cypher.literalOf(s.substring(1, length - 1)));
				}
				else if (sw && length > 1 && cnt.getAsLong() == 1) {
					return lhs.endsWith(Cypher.literalOf(s.substring(1)));
				}
				else if (ew && length > 1 && cnt.getAsLong() == 1) {
					return lhs.startsWith(Cypher.literalOf(s.substring(0, length - 1)));
				}
				rhs = Cypher.literalOf(s.replaceAll("%+", ".*").replace("_", "."));
			}
			else {
				rhs = expression(like.$arg2());
			}
			return lhs.matches(rhs);
		}

		private Condition rowCondition(Row r1, Row r2,
				BiFunction<? super Expression, ? super Expression, ? extends Condition> comp,
				BiFunction<? super Expression, ? super Expression, ? extends Condition> last) {
			Condition result = last.apply(expression(r1.field(r1.size() - 1)), expression(r2.field(r1.size() - 1)));

			for (int i = r1.size() - 2; i >= 0; i--) {
				Expression e1 = expression(r1.field(i));
				Expression e2 = expression(r2.field(i));
				result = comp.apply(e1, e2).or(e1.eq(e2).and(result));
			}

			return result;
		}

		private List<PatternElement> resolveTableOrJoin(Table<?> t) {
			var relationship = this.resolvedRelationships.get(Cypher.name(t.getName()));
			if (relationship != null) {
				return List.of(relationship);
			}

			if (t instanceof QOM.JoinTable<?, ? extends Table<?>> joinTable) {
				return resolveJoin(joinTable);
			}

			if (t instanceof TableAlias<?> ta) {
				// Only the aliased table is part of the pattern
				var patternElements = withoutBinding(() -> resolveTableOrJoin(ta.$aliased()));
				var resolved = (patternElements.size() == 1) ? patternElements.get(0) : null;
				if ((resolved instanceof Node || resolved instanceof Relationship) && !ta.$alias().empty()) {
					return List.of(nodeOrPattern(ta.$aliased(), ta.$alias().last()));
				}
				else {
					throw unsupported(ta);
				}
			}
			else {
				return List.of(nodeOrPattern(t, t.getName()));
			}
		}

		/**
		 * Runs a lookup of pattern elements that are not part of the resulting pattern.
		 * The keys of the resolved relationships and names are stored before the lookup
		 * is executed and restored after, so that the lookup does not add more bindings.
		 * @param lookup the lookup to run
		 * @param <T> the type of the result
		 * @return the result of the lookup
		 */
		private <T> T withoutBinding(Supplier<T> lookup) {
			var ogRelationshipKeys = new HashSet<>(this.resolvedRelationships.keySet());
			var ogGeneratedNameKeys = new HashSet<>(this.generatedNames.keySet());
			try {
				return lookup.get();
			}
			finally {
				this.resolvedRelationships.keySet().retainAll(ogRelationshipKeys);
				this.generatedNames.keySet().retainAll(ogGeneratedNameKeys);
			}
		}

		private PatternElement nodeOrPattern(Table<?> t, String name) {
			var primaryLabel = labelOrType(t);
			var symbolicName = symbolicName(Objects.requireNonNull(name));

			var relationship = this.resolvedRelationships.get(symbolicName);
			if (relationship != null) {
				return relationship;
			}

			var tableExists = false;
			if (this.databaseMetaData != null) {
				try (var resultSet = this.databaseMetaData.getTables(null, null, primaryLabel,
						new String[] { "TABLE", "RELATIONSHIP" })) {
					while (resultSet.next()) {
						var type = resultSet.getString("TABLE_TYPE");
						if ("TABLE".equals(type)) {
							tableExists = true;
							break;
						}
						else if ("RELATIONSHIP".equals(type)) {
							var definition = resultSet.getString("REMARKS").split("\n");
							relationship = Cypher.node(definition[0])
								.named(unboundName(t, NODE_NAME_START, NODE_NAME_START, null))
								.relationshipTo(Cypher.node(definition[2])
									.named(unboundName(t, NODE_NAME_END, NODE_NAME_END, null)), definition[1])
								.named(symbolicName);
						}
					}
				}
				catch (SQLException ex) {
					throw new RuntimeException(ex);
				}
			}

			if (!tableExists && relationship == null && this.relationshipPattern != null) {
				var matcher = this.relationshipPattern.matcher(primaryLabel);
				if (matcher.matches()) {
					relationship = Cypher.node(namedGroupOrIndex(matcher, NG_START, 1))
						.named(unboundName(t, NODE_NAME_START, NODE_NAME_START, null))
						.relationshipTo(
								Cypher.node(namedGroupOrIndex(matcher, NG_END, 2))
									.named(unboundName(t, NODE_NAME_END, NODE_NAME_END, null)),
								namedGroupOrIndex(matcher, NG_RELTYPE, 3))
						.named(symbolicName);
				}
			}

			if (relationship != null) {
				this.resolvedRelationships.put(symbolicName, relationship);
				return relationship;
			}
			return Cypher.node(primaryLabel).named(symbolicName);
		}

		String namedGroupOrIndex(Matcher m, String name, int idx) {
			try {
				return m.group(name);
			}
			catch (IllegalArgumentException ex) {
				return m.group(idx);
			}
		}

		// Yep, this is complex, and no, there is not a single, unused assignment in this
		// method, thank you very much sonar
		@SuppressWarnings({ "squid:S3776", "squid:S1854" })
		private List<PatternElement> resolveJoin(QOM.JoinTable<?, ? extends Table<?>> joinTable) {
			if (joinTable instanceof QOM.NaturalFullJoin<?>) {
				throw unsupported(joinTable);
			}
			var join = JoinDetails.of(joinTable);

			String relType = null;
			SymbolicName relSymbolicName = null;
			// An unaliased relationship table may give its name to the relationship
			Table<?> relationshipTable = null;

			PatternElement lhs;

			Table<?> t1 = joinTable.$table1();
			if (t1 instanceof QOM.JoinTable<?, ? extends Table<?>> lhsJoin) {
				lhs = resolveTableOrJoin(lhsJoin.$table1()).get(0);
				var eqJoin2 = JoinDetails.of(lhsJoin);
				var relationship = tryToIntegrateNodeAndVirtualTable(lhs, resolveTableOrJoin(lhsJoin.$table2()).get(0),
						eqJoin2.eq);
				if (relationship != null) {
					lhs = relationship;
				}
				else {
					relType = labelOrType(lhsJoin.$table2());
					if (lhsJoin.$table2() instanceof TableAlias<?> tableAlias) {
						relSymbolicName = symbolicName(tableAlias.getName());
					}
					else {
						relationshipTable = lhsJoin.$table2();
					}
				}
			}
			else if (join.eq != null) {
				lhs = resolveTableOrJoin(t1).get(0);
				relType = type(t1, join.eq.$arg2());
			}
			else if (join.join != null && join.join.$using().isEmpty()) {
				throw unsupported(joinTable);
			}
			else {
				lhs = resolveTableOrJoin(t1).get(0);
				relType = (join.join != null) ? type(t1, join.join.$using().get(0)) : null;
			}

			if (relSymbolicName == null && relType != null) {
				relSymbolicName = symbolicName(unboundName(joinTable, "relationship", relType, relationshipTable));
			}

			PatternElement rhs = resolveTableOrJoin(joinTable.$table2()).get(0);

			if (lhs instanceof ExposesRelationships<?> from && rhs instanceof Node to) {
				var relationship = tryToIntegrateNodeAndVirtualTable(lhs, rhs, join.eq);
				if (relationship != null) {
					return List.of(relationship);
				}

				List<PatternElement> resolved = new ArrayList<>();

				// Figure out the left most driving table of the join and check if it's in
				// the relationship
				Table<?> leftMost = joinTable.$table1();
				while (leftMost instanceof QOM.JoinTable<?, ?> tab) {
					leftMost = tab.$table1();
				}
				var hlp = resolveTableOrJoin(leftMost).get(0);
				// We have one single previous relationship, the left most node matching
				// the leftmost table and the previous table is a join table.
				// Future safety check might actually be comparing the equals operators,
				// too.
				if (from instanceof Relationship r && hlp instanceof Node leftMostNode
						&& r.getLeft().getRequiredSymbolicName().equals(leftMostNode.getRequiredSymbolicName())
						&& joinTable.$table1() instanceof QOM.JoinTable<?, ?> previousJoinTable
						&& withoutBinding(() -> nodeOrPattern(previousJoinTable.$table2(),
								"ignored")) instanceof Relationship targetRelationship) {
					resolved.add(lhs);
					from = leftMostNode;
					relType = targetRelationship.getDetails().getTypes().get(0);
				}

				var direction = Relationship.Direction.LTR;
				if (join.eq != null && joinTable.$table2() instanceof TableAlias<?> ta && !ta.$alias().empty()
						&& Objects.equals(ta.$alias().last(), join.eq.$arg2().getQualifiedName().first())) {
					direction = Relationship.Direction.RTL;
				}

				relationship = from.relationshipWith(to, direction, relType);
				if (relSymbolicName != null) {
					if (relationship instanceof Relationship r) {
						relationship = r.named(relSymbolicName);
					}
					else if (relationship instanceof RelationshipChain r) {
						relationship = r.named(relSymbolicName);
					}
					this.resolvedRelationships.put(relSymbolicName, relationship);
				}
				resolved.add(relationship);
				return resolved;
			}
			else {
				var relationship = tryToIntegrateNodeAndVirtualTable(lhs, rhs, join.eq);
				if (relationship != null) {
					return List.of(relationship);
				}
			}

			throw unsupported(joinTable);
		}

		// Yep, this is complex and for crying out loud, S1854: node and rel are for sure
		// not "unused".
		@SuppressWarnings({ "squid:S3776", "squid:S1854" })
		private RelationshipPattern tryToIntegrateNodeAndVirtualTable(PatternElement lhs, PatternElement rhs,
				QOM.Eq<?> eq) {

			var node = findNodeInJoin(lhs, rhs);
			var rel = findRelInJoin(lhs, rhs);

			if (eq == null || node == null || rel == null) {
				return null;
			}

			var relationshipColumns = getColumnsOf(toTableName(rel));

			if (joinedByElementId(eq.$arg1(), eq.$arg2(), rel.getLeft())
					|| joinedByElementId(eq.$arg2(), eq.$arg1(), rel.getLeft())
					|| joinedByScopeColumn(eq.$arg1(), rel.getLeft(), relationshipColumns)
					|| joinedOnArbitraryColumns(eq, node, rel.getLeft(), relationshipColumns)) {
				var relationship = node
					.relationshipTo(rel.getRight(), rel.getDetails().getTypes().toArray(String[]::new))
					.named(rel.getRequiredSymbolicName());
				this.resolvedRelationships.put(relationship.getRequiredSymbolicName(), relationship);
				return relationship;
			}
			else if (joinedByElementId(eq.$arg1(), eq.$arg2(), rel.getRight())
					|| joinedByElementId(eq.$arg2(), eq.$arg1(), rel.getRight())
					|| joinedByScopeColumn(eq.$arg2(), rel.getRight(), relationshipColumns)
					|| joinedOnArbitraryColumns(eq, node, rel.getRight(), relationshipColumns)) {
				var relationship = rel.getLeft()
					.relationshipTo(node, rel.getDetails().getTypes().toArray(String[]::new))
					.named(rel.getRequiredSymbolicName());
				this.resolvedRelationships.put(relationship.getRequiredSymbolicName(), relationship);
				return relationship;
			}
			else if (fitsLeftOrRight(node, rel)) {
				try {
					this.useAliasForVColumn.set(false);
					Expression e1 = null;
					Expression e2 = null;
					Relationship relationship = null;
					if (isElementIdFor(eq.$arg1(), rel.getLeft())) {
						relationship = node
							.relationshipTo(rel.getRight(), rel.getDetails().getTypes().toArray(String[]::new))
							.named(rel.getRequiredSymbolicName());
						e1 = makeId(relationship.getLeft(), null);
						e2 = makeId(relationship, null);
					}
					else if (isElementIdFor(eq.$arg1(), rel.getRight())) {
						relationship = rel.getLeft()
							.relationshipTo(node, rel.getDetails().getTypes().toArray(String[]::new))
							.named(rel.getRequiredSymbolicName());
						e1 = makeId(relationship.getRight(), null);
						e2 = makeId(relationship, null);
					}

					if (relationship != null) {
						relationship = (Relationship) relationship.where(Cypher.isEqualTo(e1, e2));
						this.resolvedRelationships.put(relationship.getRequiredSymbolicName(), relationship);
						return relationship;
					}
				}
				finally {
					this.useAliasForVColumn.set(true);
				}
			}

			return null;
		}

		private static boolean joinedByElementId(Field<?> src, Field<?> target, Node targetNode) {
			return isElementId(src) && isVirtualIdColumnForNode(targetNode, target.$name().last());
		}

		private static boolean joinedByScopeColumn(Field<?> src, Node targetNode,
				Set<CachedColumn> relationshipColumns) {
			return relationshipColumns.stream()
				.anyMatch(c -> c.name().equals(src.getName()) && label(targetNode).equals(c.scopeTable));
		}

		// No assigment in there is useless, thank you very much SonarQube.
		@SuppressWarnings("squid:S1854")
		private boolean joinedOnArbitraryColumns(QOM.Eq<?> eq, Node src, Node target,
				Set<CachedColumn> relationshipColumns) {
			var srcLabel = label(src);
			var targetLabel = label(target);
			var colLeftPresent = srcLabel.equals(targetLabel) && getColumnsOf(srcLabel).stream()
				.anyMatch(c -> c.name().equals(eq.$arg1().getName()) || c.name().equals(eq.$arg2().getName()));
			return colLeftPresent && relationshipColumns.stream()
				.anyMatch(c -> c.name().equals(eq.$arg1().getName()) || c.name().equals(eq.$arg2().getName()));
		}

		private static String toTableName(PatternElement patternElement) {
			if (patternElement instanceof Relationship relationship) {
				return "%s_%s_%s".formatted(toTableName(relationship.getLeft()),
						String.join("", relationship.getDetails().getTypes()), toTableName(relationship.getRight()));
			}
			else if (patternElement instanceof Node node) {
				return node.getLabels().stream().map(NodeLabel::getValue).collect(Collectors.joining());
			}
			else {
				throw new IllegalArgumentException("Cannot derive a table name for " + patternElement);
			}
		}

		private static Node findNodeInJoin(PatternElement lhs, PatternElement rhs) {
			Node node;
			if (lhs instanceof Node hlp) {
				node = hlp;
			}
			else if (rhs instanceof Node hlp) {
				node = hlp;
			}
			else {
				node = null;
			}
			return node;
		}

		private static Relationship findRelInJoin(PatternElement lhs, PatternElement rhs) {
			Relationship rel;
			if (lhs instanceof Relationship hlp) {
				rel = hlp;
			}
			else if (rhs instanceof Relationship hlp) {
				rel = hlp;
			}
			else {
				rel = null;
			}
			return rel;
		}

		static boolean isElementId(Field<?> field) {
			var matcher = ELEMENT_ID_PATTERN.matcher(Objects.requireNonNull(field.$name().last()));
			if (!matcher.matches()) {
				return false;
			}
			var prefix = matcher.group("prefix");
			return prefix == null || prefix.isBlank() || "element".equalsIgnoreCase(prefix);
		}

		static boolean isElementIdFor(Field<?> field, Node node) {
			if (!isElementId(field)) {
				return false;
			}

			return node.getLabels().stream().anyMatch(l -> l.getValue().equals(field.$name().first()));
		}

		static String isFkId(Field<?> field) {
			var matcher = ELEMENT_ID_PATTERN.matcher(Objects.requireNonNull(field.$name().last()));
			if (!matcher.matches()) {
				return null;
			}
			var prefix = matcher.group("prefix");
			return (prefix != null && !prefix.isBlank()) ? prefix : null;
		}

		private static boolean fitsLeftOrRight(Node node, Relationship relationship) {
			boolean result = node.getLabels()
				.stream()
				.map(NodeLabel::getValue)
				.anyMatch(l -> relationship.getLeft()
					.getLabels()
					.stream()
					.map(NodeLabel::getValue)
					.anyMatch(r -> r.equals(l)));
			if (result) {
				return result;
			}
			return node.getLabels()
				.stream()
				.map(NodeLabel::getValue)
				.anyMatch(l -> relationship.getRight()
					.getLabels()
					.stream()
					.map(NodeLabel::getValue)
					.anyMatch(r -> r.equals(l)));
		}

		private static boolean isVirtualIdColumnForNode(Node node, String needle) {
			if (needle == null) {
				return false;
			}

			return node.getLabels()
				.stream()
				.map(NodeLabel::getValue)
				.map("v$%s_id"::formatted)
				.anyMatch(needle::equalsIgnoreCase);
		}

		private static boolean isLabelOfNode(Node node, String needle, UnaryOperator<String> transformer) {
			if (needle == null) {
				return false;
			}

			var target = transformer.apply(needle);
			return node.getLabels().stream().map(NodeLabel::getValue).map(transformer).anyMatch(target::equals);
		}

		private static String label(Node node) {
			return node.getLabels().get(0).getValue();
		}

		private String labelOrType(Table<?> tableOrAlias) {

			var t = (tableOrAlias instanceof TableAlias<?> ta) ? ta.$aliased() : tableOrAlias;
			var comment = t.getComment();
			if (!comment.isBlank()) {
				var localConfig = Arrays.stream(comment.split(","))
					.map(s -> s.split("="))
					.collect(Collectors.toMap(a -> a[0], a -> a[1]));
				return localConfig.getOrDefault("label", t.getName());
			}

			return this.config.getTableToLabelMappings()
				.entrySet()
				.stream()
				.filter(e -> e.getKey().equalsIgnoreCase(t.getName()))
				.findFirst()
				.map(Map.Entry::getValue)
				.orElseGet(t::getName);
		}

		private String type(Table<?> tableOrAlias, Field<?> field) {
			var t = (tableOrAlias instanceof TableAlias<?> ta) ? ta.$aliased() : tableOrAlias;
			var key = t.getName() + "." + field.getName();

			return this.config.getJoinColumnsToTypeMappings()
				.entrySet()
				.stream()
				.filter(e -> e.getKey().equalsIgnoreCase(key))
				.findFirst()
				.map(Map.Entry::getValue)
				.orElseGet(() -> relationshipTypeName(field));
		}

	}

	record CbvPointer(Table<?> table, String viewName, String alias) {
		static CbvPointer of(Table<?> table) {
			var name = table.$name().first();
			var alias = name;
			if (table instanceof TableAlias<?> tableAlias) {
				name = tableAlias.$aliased().$name().first();
			}
			return new CbvPointer(table, name, alias);
		}
	}

	record CachedColumn(String name, boolean isGenerated, String scopeTable) {
		String unscopedName() {
			return (this.scopeTable != null) ? this.name.replace(this.scopeTable.toLowerCase(Locale.ROOT) + "_", "")
					: this.name;
		}
	}

	record WithClauseResult(OngoingReading reading, Supplier<List<Expression>> returnExpressionsSupplier) {
	}

}
