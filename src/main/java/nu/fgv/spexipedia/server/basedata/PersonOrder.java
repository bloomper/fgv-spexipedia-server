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
import org.jspecify.annotations.Nullable;

import java.text.Collator;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/**
 * How a spex page orders the people of a task category (spec 4.2), as editors choose per category. The page shows a
 * category's tasks each with its people; the order decides both. Visitors see nicknames only, so for them people come
 * by nickname whatever the order.
 * <p>
 * Spexregister gives a person's given names and surname apart; when it gives only the whole name, the last word is
 * taken as the last name and the rest as the first.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
public enum PersonOrder {

    /**
     * By task (its position, then its name), and within a task by last name, then first name. The default.
     */
    TASK_LAST_NAME(true, true),
    /**
     * By task, and within a task by first name, then last name.
     */
    TASK_FIRST_NAME(true, false),
    /**
     * By last name, then first name; tasks by the first of their people.
     */
    LAST_NAME(false, true),
    /**
     * By first name, then last name; tasks by the first of their people.
     */
    FIRST_NAME(false, false);

    public static final PersonOrder DEFAULT = TASK_LAST_NAME;

    private final boolean byTask;
    private final boolean lastNameFirst;

    PersonOrder(final boolean byTask, final boolean lastNameFirst) {
        this.byTask = byTask;
        this.lastNameFirst = lastNameFirst;
    }

    private static Collator collator() {
        final Collator collator = Collator.getInstance(Locale.forLanguageTag("sv-SE"));

        collator.setStrength(Collator.SECONDARY);
        return collator;
    }

    /**
     * What a person is sorted by: the name, last name first or not, else (visitors) the nickname.
     */
    String key(final PersonDto person) {
        if (person.name() == null || person.name().isBlank()) {
            return Objects.requireNonNullElse(person.nickname(), "");
        }

        final String first = person.firstName() == null ? "" : person.firstName().strip();
        final String last = person.lastName() == null ? "" : person.lastName().strip();

        if (!first.isEmpty() || !last.isEmpty()) {
            return (lastNameFirst ? last + " " + first : first + " " + last).strip();
        }

        final String name = person.name().strip();
        final int space = name.lastIndexOf(' ');

        if (space < 0 || !lastNameFirst) {
            return name;
        }
        return name.substring(space + 1) + " " + name.substring(0, space);
    }

    /**
     * The people in this order; ties by nickname.
     */
    public List<PersonDto> sort(final List<PersonDto> people) {
        final Collator collator = collator();

        return people.stream()
                .sorted(Comparator.comparing(this::key, collator)
                        .thenComparing(p -> Objects.requireNonNullElse(p.nickname(), ""), collator))
                .toList();
    }

    /**
     * The tasks of one category in this order, each with its people already sorted.
     *
     * @param task   a holder's task
     * @param people a holder's people, sorted by {@link #sort}
     */
    public <T> Comparator<T> tasks(final Function<T, BaseDataDtos.TaskDto> task, final Function<T, List<PersonDto>> people) {
        final Collator collator = collator();
        final Comparator<T> byTask = Comparator.comparing((T h) -> task.apply(h).position())
                .thenComparing(h -> task.apply(h).name(), collator);

        if (byTask()) {
            return byTask;
        }
        return Comparator.comparing((T h) -> firstKey(people.apply(h)), collator).thenComparing(byTask);
    }

    private String firstKey(final List<PersonDto> people) {
        return people.isEmpty() ? "" : key(people.getFirst());
    }

    public boolean byTask() {
        return byTask;
    }

    public static PersonOrder orDefault(final @Nullable PersonOrder order) {
        return order == null ? DEFAULT : order;
    }
}
