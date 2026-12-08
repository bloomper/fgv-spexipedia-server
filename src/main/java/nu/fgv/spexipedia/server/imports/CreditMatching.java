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

import nu.fgv.spexipedia.server.people.PersonDto;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which spexare a credit written as a name means. Credits are written the way people are known in the spex: by full
 * name, by nickname alone ({@code Kele}) or with the nickname in quotes ({@code Fredrik ”Frasse” Ireholm}, in any kind
 * of quotation marks). A name matches when exactly one published spexare has it; a nickname alone also does, unless the
 * credit is for someone outside FGV (a composer called Verdi is not a spexare nicknamed Verdi).
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
final class CreditMatching {

    private static final Pattern QUOTED = Pattern.compile("^(.*?)\\s*[\"\u201C\u201D\u201E\u00AB\u00BB\u2019\u2018'](.+?)[\"\u201C\u201D\u201E\u00AB\u00BB\u2019\u2018']\\s*(.*)$");

    /**
     * @param plain    the name without the quoted nickname, which is what Spexregister is asked for
     * @param nickname the nickname written in quotes, if any
     */
    record Written(String plain, @Nullable String nickname) {

        static Written of(final String name) {
            final Matcher quoted = QUOTED.matcher(name.strip());

            if (!quoted.matches() || quoted.group(2).isBlank()) {
                return new Written(name.strip().replaceAll("\\s+", " "), null);
            }
            return new Written((quoted.group(1) + " " + quoted.group(3)).strip().replaceAll("\\s+", " "), quoted.group(2).strip());
        }
    }

    private CreditMatching() {
    }

    /**
     * The spexare among those found for {@code written.plain()} that the credit names: by name; failing that, for a
     * single word, by nickname. More than one means the credit is ambiguous (the caller then leaves it unresolved).
     */
    static List<PersonDto> pick(final Written written, final List<PersonDto> found, final boolean nicknameAllowed) {
        final List<PersonDto> byName = found.stream()
                .filter(person -> person.name() != null && person.name().equalsIgnoreCase(written.plain()))
                .toList();

        if (byName.size() > 1 && written.nickname() != null) {
            final List<PersonDto> narrowed = byName.stream()
                    .filter(person -> person.nickname() != null && person.nickname().equalsIgnoreCase(written.nickname()))
                    .toList();

            return narrowed.isEmpty() ? byName : narrowed;
        }
        if (!byName.isEmpty() || !nicknameAllowed || written.plain().contains(" ")) {
            return byName;
        }
        return found.stream().filter(person -> person.nickname() != null && person.nickname().equalsIgnoreCase(written.plain())).toList();
    }
}
