/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */


package nu.fgv.spexipedia.server.user;

import nu.fgv.spexipedia.server.util.security.SecurityUtil;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves the caller from the access token. Spexipedia keeps no record of who logs in.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
@Service
public class CallerService {

    private static final String PREFIX = "ROLE_" + SecurityUtil.CLIENT_ID + "_";

    public static Caller fromJwt(final Jwt jwt, final Collection<String> authorities) {
        final Set<Role> roles = EnumSet.noneOf(Role.class);
        final Set<App> apps = EnumSet.noneOf(App.class);

        authorities.stream()
                .filter(authority -> authority.startsWith(PREFIX))
                .map(authority -> authority.substring(PREFIX.length()))
                .forEach(role -> {
                    for (final Role candidate : Role.values()) {
                        if (candidate.name().equals(role)) {
                            roles.add(candidate);
                        }
                    }
                });

        for (final App app : App.values()) {
            if (authorities.contains("ROLE_" + app.clientId() + "_USER")) {
                apps.add(app);
            }
        }
        // A service account's token may have no subject; it never acts as a user, so its client id stands in
        final String subject = Objects.requireNonNull(firstText(jwt.getSubject(), "client:" + jwt.getClaimAsString("azp")));
        final String username = Objects.requireNonNullElse(firstText(jwt.getClaimAsString("preferred_username"), jwt.getClaimAsString("email")), subject);

        return new Caller(subject, username, firstText(jwt.getClaimAsString("name"), username), roles, apps);
    }

    private static @Nullable String firstText(final @Nullable String... candidates) {
        for (final String candidate : candidates) {
            if (StringUtils.hasText(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * The caller, or an exception when there is no valid token.
     */
    public Caller current() {
        return currentIfAny().orElseThrow(() -> new AuthenticationCredentialsNotFoundException("No access token"));
    }

    /**
     * The caller, or empty for a visitor without a token.
     */
    public Optional<Caller> currentIfAny() {
        return SecurityUtil.currentJwt().map(jwt -> fromJwt(jwt, SecurityUtil.currentAuthentication()
                        .map(authentication -> authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList())
                        .orElse(List.of())))
                .map(CallerService::elevated);
    }

    /**
     * While an import runs ({@link ImportScope}), its service account writes as an editor does, through the same
     * services and their rules. Outside an import it has no such rights, so it cannot publish or call other mutations.
     */
    private static Caller elevated(final Caller caller) {
        if (!caller.isImport() || !ImportScope.active()) {
            return caller;
        }

        final Set<Role> roles = EnumSet.copyOf(caller.roles());

        roles.addAll(List.of(Role.USER, Role.AUTHOR, Role.EDITOR));
        return new Caller(caller.subject(), caller.username(), caller.displayName(), roles, caller.apps());
    }
}
