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

import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * A spexare as the viewer may see them: visitors get the nickname only; logged-in users the id and name (whole, and as
 * given names and surname, from Spexregister) too, and a link to Spexregister when they have access to it.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
public record PersonDto(@Nullable UUID id, @Nullable String nickname, @Nullable String name, @Nullable String firstName,
                        @Nullable String lastName, @Nullable String url) {
}
