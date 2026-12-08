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

package nu.fgv.spexipedia.server.imports;

import nu.fgv.spexipedia.server.imports.CreditMatching.Written;
import nu.fgv.spexipedia.server.people.PersonDto;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CreditMatchingTest {

    private static PersonDto person(final String nickname, final String name) {
        return new PersonDto(UUID.randomUUID(), nickname, name, null, null, null);
    }

    @Test
    void aNicknameWrittenInAnyQuotesIsTakenOffForTheSearch() {
        assertThat(Written.of("Fredrik \u201DFrasse\u201D Ireholm")).isEqualTo(new Written("Fredrik Ireholm", "Frasse"));
        assertThat(Written.of("Carl \"Skutt\" Janson")).isEqualTo(new Written("Carl Janson", "Skutt"));
        assertThat(Written.of("Johan \u201CAlv\u201D  Borglin")).isEqualTo(new Written("Johan Borglin", "Alv"));
        assertThat(Written.of("Kele")).isEqualTo(new Written("Kele", null));
        assertThat(Written.of("Sven Landström")).isEqualTo(new Written("Sven Landström", null));
    }

    @Test
    void aFullNameMatchesBySpexaresName() {
        final PersonDto sven = person("Sven", "Sven Landström");

        assertThat(CreditMatching.pick(Written.of("sven landström"), List.of(sven, person("Kele", "Kjell Andersson")), true)).containsExactly(sven);
    }

    @Test
    void twoSpexareWithOneNameAreToldApartByTheNicknameInQuotes() {
        final PersonDto frasse = person("Frasse", "Fredrik Ireholm");
        final PersonDto other = person("Fredde", "Fredrik Ireholm");

        assertThat(CreditMatching.pick(Written.of("Fredrik \u201DFrasse\u201D Ireholm"), List.of(frasse, other), true)).containsExactly(frasse);
        assertThat(CreditMatching.pick(Written.of("Fredrik Ireholm"), List.of(frasse, other), true)).containsExactly(frasse, other);
    }

    @Test
    void aSingleWordMatchesByNicknameUnlessTheCreditIsForSomeoneOutsideFgv() {
        final PersonDto kele = person("Kele", "Kjell Andersson");
        final PersonDto verdi = person("Verdi", "Giuseppe Johansson");

        assertThat(CreditMatching.pick(Written.of("Kele"), List.of(kele), true)).containsExactly(kele);
        assertThat(CreditMatching.pick(Written.of("Verdi"), List.of(verdi), false)).isEmpty();
    }

    @Test
    void aNicknameSharedBySeveralSpexareIsAmbiguousAndAFullNameIsNeverMatchedByNickname() {
        assertThat(CreditMatching.pick(Written.of("Sigge"), List.of(person("Sigge", "A B"), person("Sigge", "C D")), true)).hasSize(2);
        assertThat(CreditMatching.pick(Written.of("Kjell Kele"), List.of(person("Kjell Kele", "Kjell Andersson")), true)).isEmpty();
    }
}
