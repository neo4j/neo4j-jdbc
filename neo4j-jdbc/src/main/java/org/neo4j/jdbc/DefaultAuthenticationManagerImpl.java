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
package org.neo4j.jdbc;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.neo4j.jdbc.authn.spi.Authentication;
import org.neo4j.jdbc.authn.spi.ExpiringAuthentication;
import org.neo4j.jdbc.events.ConnectionListener;
import org.neo4j.jdbc.events.ConnectionListener.NewAuthenticationEvent;

final class DefaultAuthenticationManagerImpl implements AuthenticationManager {

	private final URI targetUrl;

	private final Supplier<Authentication> authenticationSupplier;

	private volatile AuthenticationAndState currentAuthentication;

	private final Clock clock;

	/**
	 * Refresh will take place a bit before "now", so that any clock drift, a bad timing
	 * or early revokation might be taken care off.
	 */
	private final Duration refreshOffset;

	private final List<ConnectionListener> listeners;

	DefaultAuthenticationManagerImpl(URI targetUrl, Supplier<Authentication> authenticationSupplier, Clock clock,
			Duration refreshOffset) {
		this.targetUrl = targetUrl;
		this.authenticationSupplier = authenticationSupplier;
		this.clock = clock;
		this.refreshOffset = refreshOffset;
		this.listeners = new ArrayList<>();
	}

	boolean isValid(Authentication authentication) {

		if (authentication == null) {
			return false;
		}

		if (authentication instanceof ExpiringAuthentication expiringAuthentication) {
			var expiresAt = expiringAuthentication.expiresAt();
			return expiresAt == null || expiresAt.minus(this.refreshOffset).isAfter(Instant.now(this.clock));
		}
		return true;
	}

	@Override
	public Authentication getOrRefresh() {

		var hlp = this.currentAuthentication;
		boolean isNew = false;
		if (hlp == null) {
			synchronized (this) {
				hlp = this.currentAuthentication;
				if (hlp == null) {
					this.currentAuthentication = new AuthenticationAndState(this.authenticationSupplier.get(),
							State.NEW);
					hlp = this.currentAuthentication;
					isNew = true;
				}
			}
		}
		if (!isNew) {
			synchronized (this) {
				if (isValid(hlp.authentication)) {
					this.currentAuthentication = new AuthenticationAndState(hlp.authentication, State.NEW);
				}
				else {
					this.currentAuthentication = new AuthenticationAndState(this.authenticationSupplier.get(),
							State.REFRESHED);
				}
				hlp = this.currentAuthentication;
			}
		}
		var eventState = hlp.state.toEventState();
		if (eventState != null) {
			this.notifyListeners(new NewAuthenticationEvent(this.targetUrl, eventState));
		}
		return hlp.authentication();
	}

	void notifyListeners(NewAuthenticationEvent event) {
		this.listeners.forEach(listener -> listener.onNewAuthentication(event));
	}

	@Override
	public void addListener(ConnectionListener connectionListener) {
		this.listeners.add(Objects.requireNonNull(connectionListener));
	}

	@Override
	public void removeListeners(Predicate<? super ConnectionListener> filter) {
		this.listeners.removeIf(filter);
	}

	enum State {

		NEW, REUSED, REFRESHED;

		NewAuthenticationEvent.State toEventState() {
			return switch (this) {
				case NEW -> NewAuthenticationEvent.State.NEW;
				case REFRESHED -> NewAuthenticationEvent.State.REFRESHED;
				default -> null;
			};
		}

	}

	record AuthenticationAndState(Authentication authentication, State state) {

	}

}
