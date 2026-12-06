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

package nu.fgv.spexipedia.server.people;

import nu.fgv.spexipedia.server.TestCallers;
import nu.fgv.spexipedia.server.config.SpexipediaProperties;
import nu.fgv.spexipedia.server.people.SpexregisterClient.Participant;
import nu.fgv.spexipedia.server.people.SpexregisterClient.PeopleUnavailableException;
import nu.fgv.spexipedia.server.people.SpexregisterClient.Spexare;
import nu.fgv.spexipedia.server.user.CallerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Section 5.3 of the spec: visitors get nicknames only, and Spexregister is never asked for names on their behalf.
 */
class PeopleServiceTest {

    private static final UUID SPEX = UUID.randomUUID();
    private static final UUID WITH_NICKNAME = UUID.randomUUID();
    private static final UUID WITHOUT_NICKNAME = UUID.randomUUID();

    private final SpexregisterClient client = mock(SpexregisterClient.class);
    private final CallerService callerService = mock(CallerService.class);
    private PeopleService service;

    @BeforeEach
    void setUp() {
        final SpexipediaProperties properties = mock(SpexipediaProperties.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);

        when(properties.apps().spexregister().webUrl()).thenReturn("https://register.example/");
        service = new PeopleService(client, callerService, properties);
    }

    @Test
    void visitorsSeeNicknamesOnlyAndNamesAreNeverAskedFor() {
        when(callerService.currentIfAny()).thenReturn(Optional.empty());
        when(client.participants(List.of(SPEX), false)).thenReturn(List.of(
                new Participant(WITH_NICKNAME, "Basen", "Bertil Basson", "Bertil", "Basson", SPEX, List.of(), List.of()),
                new Participant(WITHOUT_NICKNAME, null, null, null, null, SPEX, List.of(), List.of())));

        final List<PeopleService.Shown> shown = service.participants(List.of(SPEX)).orElseThrow();

        assertThat(shown).singleElement().satisfies(s -> {
            assertThat(s.person().nickname()).isEqualTo("Basen");
            // Even were Spexregister to send names, a visitor gets none
            assertThat(s.person().name()).isNull();
            assertThat(s.person().firstName()).isNull();
            assertThat(s.person().lastName()).isNull();
            assertThat(s.person().id()).isNull();
            assertThat(s.person().url()).isNull();
        });
        verify(client).participants(List.of(SPEX), false);
    }

    @Test
    void membersSeeNamesAndALinkWhenTheyHaveAccessToSpexregister() {
        when(callerService.currentIfAny()).thenReturn(Optional.of(TestCallers.memberWithApps()));
        when(client.spexare(any(), eq(true))).thenReturn(List.of(new Spexare(WITHOUT_NICKNAME, null, "Greta Maria Gitarr", " Greta Maria ", "Gitarr")));

        assertThat(service.spexare(List.of(WITHOUT_NICKNAME)).orElseThrow().get(WITHOUT_NICKNAME)).satisfies(person -> {
            assertThat(person.name()).isEqualTo("Greta Maria Gitarr");
            assertThat(person.firstName()).isEqualTo("Greta Maria");
            assertThat(person.lastName()).isEqualTo("Gitarr");
            assertThat(person.url()).isEqualTo("https://register.example/spexare/" + WITHOUT_NICKNAME);
        });
    }

    @Test
    void membersWithoutAccessToSpexregisterGetNoLink() {
        when(callerService.currentIfAny()).thenReturn(Optional.of(TestCallers.member()));
        when(client.spexare(any(), eq(true))).thenReturn(List.of(new Spexare(WITH_NICKNAME, "Basen", "Bertil Basson", "Bertil", "Basson")));

        assertThat(service.spexare(List.of(WITH_NICKNAME)).orElseThrow().get(WITH_NICKNAME).url()).isNull();
    }

    @Test
    void visitorsGetSpexareByIdThoughTheirIdIsNotShown() {
        when(callerService.currentIfAny()).thenReturn(Optional.empty());
        when(client.spexare(any(), eq(false))).thenReturn(List.of(new Spexare(WITH_NICKNAME, "Basen", null, null, null),
                new Spexare(WITHOUT_NICKNAME, null, null, null, null)));

        assertThat(service.spexare(List.of(WITH_NICKNAME, WITHOUT_NICKNAME)).orElseThrow())
                .containsOnlyKeys(WITH_NICKNAME)
                .hasEntrySatisfying(WITH_NICKNAME, person -> assertThat(person.id()).isNull());
    }

    @Test
    void anUnavailableSpexregisterIsTold() {
        when(callerService.currentIfAny()).thenReturn(Optional.empty());
        when(client.participants(any(), anyBoolean())).thenThrow(new PeopleUnavailableException("down"));

        assertThat(service.participants(List.of(SPEX))).isEmpty();
    }
}
