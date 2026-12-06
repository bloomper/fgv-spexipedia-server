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

package nu.fgv.spexipedia.server.basedata;

import nu.fgv.spexipedia.server.people.PersonDto;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PersonOrderTest {

    private static PersonDto person(final String name, final String firstName, final String lastName) {
        return new PersonDto(null, null, name, firstName, lastName, null);
    }

    @Test
    void sortsBySpexregistersSurnameNotTheLastWord() {
        // A surname of two words: "van der Berg" comes before "Andersson" only if the last word were taken
        final PersonDto anna = person("Anna van der Berg", "Anna", "van der Berg");
        final PersonDto bo = person("Bo Andersson", "Bo", "Andersson");
        final PersonDto cilla = person("Cilla Maria Öberg", "Cilla Maria", "Öberg");

        assertThat(PersonOrder.LAST_NAME.sort(List.of(anna, bo, cilla))).containsExactly(bo, anna, cilla);
        assertThat(PersonOrder.FIRST_NAME.sort(List.of(cilla, bo, anna))).containsExactly(anna, bo, cilla);
    }

    @Test
    void guessesTheSurnameFromTheLastWordWhenSpexregisterGivesOnlyTheName() {
        final PersonDto anna = person("Anna van der Berg", null, null);
        final PersonDto bo = person("Bo Andersson", null, null);

        assertThat(PersonOrder.LAST_NAME.sort(List.of(bo, anna))).containsExactly(bo, anna);
        assertThat(PersonOrder.LAST_NAME.key(anna)).isEqualTo("Berg Anna van der");
    }

    @Test
    void visitorsAreSortedByNickname() {
        final PersonDto basen = new PersonDto(null, "Basen", null, null, null, null);
        final PersonDto annan = new PersonDto(null, "Annan", null, null, null, null);

        assertThat(PersonOrder.TASK_LAST_NAME.sort(List.of(basen, annan))).containsExactly(annan, basen);
    }
}
