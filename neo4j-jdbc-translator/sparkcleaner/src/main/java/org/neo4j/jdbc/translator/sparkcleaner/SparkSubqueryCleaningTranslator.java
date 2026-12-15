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
package org.neo4j.jdbc.translator.sparkcleaner;

import java.sql.DatabaseMetaData;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.antlr.v4.runtime.BailErrorStrategy;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.Lexer;
import org.antlr.v4.runtime.Parser;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.TokenStream;
import org.antlr.v4.runtime.atn.PredictionMode;
import org.antlr.v4.runtime.misc.ParseCancellationException;
import org.neo4j.cypher.internal.parser.v25.Cypher25Lexer;
import org.neo4j.cypher.internal.parser.v25.Cypher25Parser;
import org.neo4j.cypher.internal.parser.v5.Cypher5Lexer;
import org.neo4j.cypher.internal.parser.v5.Cypher5Parser;
import org.neo4j.jdbc.translator.spi.Translator;

/**
 * This translator will search for the occurrence of {@literal SPARK_GEN_SUBQ_} in a query
 * before passing it on towards to the next translator. If such a literal is found, a
 * check if it might be a spark subquery containing cypher instead of SQL is performed.
 * The check is performed by parsing it as Cypher 5 first and Cypher 25 second.
 *
 * @author Michael J. Simons
 * @since 6.1.2
 */
final class SparkSubqueryCleaningTranslator implements Translator {

	private static final Pattern SUBQUERY_PATTERN = Pattern.compile(
			"(?ims)SELECT\\s+\\*\\s+FROM\\s+\\((.*?)\\)\\s+SPARK_GEN_SUBQ_\\d+(?:(?!SPARK_GEN_SUBQ_\\d|\\)).)*\\z");

	private final int precedence;

	SparkSubqueryCleaningTranslator(int precedence) {
		this.precedence = precedence;
	}

	@Override
	public int getOrder() {
		return this.precedence;
	}

	@Override
	public String translate(String statement, DatabaseMetaData optionalDatabaseMetaData) {
		if (!mightBeASparkQuery(statement)) {
			return null;
		}

		var extractedSubquery = extractSubquery(statement);
		return extractedSubquery.filter(statement1 -> canParseAsCypher5(statement1) || canParseAsCypher25(statement1))
			.map(v -> """
					/*+ NEO4J FORCE_CYPHER */
					CALL {%s} RETURN * LIMIT 1
					""".formatted(v).strip())
			.orElse(null);
	}

	static boolean mightBeASparkQuery(String statement) {
		return statement != null && statement.toUpperCase(Locale.ROOT).contains("SPARK_GEN_SUBQ");
	}

	static Optional<String> extractSubquery(String statement) {
		var matcher = SUBQUERY_PATTERN.matcher(statement);
		if (!matcher.matches()) {
			return Optional.empty();
		}
		return Optional.of(matcher.group(1).trim());
	}

	static boolean canParseAsCypher5(String statement) {
		return canParse(statement, Cypher5Lexer::new, Cypher5Parser::new, Cypher5Parser::statements);
	}

	static boolean canParseAsCypher25(String statement) {
		return canParse(statement, Cypher25Lexer::new, Cypher25Parser::new, Cypher25Parser::statements);
	}

	private static <P extends Parser> boolean canParse(String statement, Function<CharStream, Lexer> lexerFactory,
			Function<TokenStream, P> parserFactory, Consumer<P> entryPoint) {

		var lexer = lexerFactory.apply(CharStreams.fromString(statement));
		lexer.removeErrorListeners();
		lexer.addErrorListener(ThrowingErrorListener.INSTANCE);
		var tokens = new CommonTokenStream(lexer);
		try {
			// Tokenize everything upfront, so that lexer errors fail fast and are not
			// retried with the second prediction mode
			tokens.fill();
		}
		catch (ParseCancellationException ex) {
			return false;
		}
		var parser = parserFactory.apply(tokens);
		parser.removeErrorListeners();
		parser.getInterpreter().setPredictionMode(PredictionMode.SLL);
		parser.setErrorHandler(new BailErrorStrategy());
		try {
			entryPoint.accept(parser);
		}
		catch (Exception ex) {
			tokens.seek(0);
			parser.reset();
			parser.getInterpreter().setPredictionMode(PredictionMode.LL);
			try {
				entryPoint.accept(parser);
			}
			catch (ParseCancellationException ex2) {
				return false;
			}
		}

		return true;
	}

	/**
	 * Turns errors reported by a lexer into a {@link ParseCancellationException} instead
	 * of printing them to the console and skipping the offending input.
	 */
	private static final class ThrowingErrorListener extends BaseErrorListener {

		static final ThrowingErrorListener INSTANCE = new ThrowingErrorListener();

		@Override
		public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol, int line, int charPositionInLine,
				String msg, RecognitionException ex) {
			throw new ParseCancellationException("line %d:%d %s".formatted(line, charPositionInLine, msg), ex);
		}

	}

}
