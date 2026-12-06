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

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Who the caller is, from the access token.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
class CallerServiceTest {

    private final CallerService service = new CallerService();

    private static Jwt jwt(final String subject, final String username) {
        final Jwt.Builder builder = Jwt.withTokenValue("t").header("alg", "none").claim("azp", "fgv-spexipedia")
                .claim("preferred_username", username).claim("name", "Lisa Lyssnare").claim("email", "lisa@spexipedia.test");

        return (subject == null ? builder : builder.subject(subject)).build();
    }

    @Test
    void rolesComeFromTheClientsAuthoritiesOnly() {
        final Caller caller = CallerService.fromJwt(jwt("s-1", "lisa@spexipedia.test"),
                List.of("ROLE_fgv-spexipedia_USER", "ROLE_fgv-spexipedia_EDITOR", "ROLE_fgv-spexipedia_UNKNOWN", "ROLE_fgv-spexregister_ADMIN"));

        assertThat(caller.roles()).containsExactlyInAnyOrder(Role.USER, Role.EDITOR);
        assertThat(caller.username()).isEqualTo("lisa@spexipedia.test");
        assertThat(caller.displayName()).isEqualTo("Lisa Lyssnare");
    }

    @Test
    void aServiceAccountWithoutSubjectIsNamedByItsClient() {
        final Caller caller = CallerService.fromJwt(jwt(null, null), List.of("ROLE_fgv-spexipedia_SYNC"));

        assertThat(caller.subject()).isEqualTo("client:fgv-spexipedia");
        assertThat(caller.isSync()).isTrue();
        assertThat(caller.isUser()).isFalse();
    }

    @Test
    void withoutATokenTheCallerIsUnauthenticated() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> service.current()).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        assertThat(service.currentIfAny()).isEmpty();
    }
}
