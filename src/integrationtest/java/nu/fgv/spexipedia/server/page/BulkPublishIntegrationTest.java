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

package nu.fgv.spexipedia.server.page;

import nu.fgv.spexipedia.server.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Publishing many spex pages and articles at once, after a migration: as publishing each one does.
 */
class BulkPublishIntegrationTest extends AbstractIntegrationTest {

    private int audited(final String action, final String entityType) {
        return jdbcClient.sql("SELECT COUNT(*) FROM audit_entry WHERE action = ? AND entity_type = ?")
                .params(action, entityType).query(Integer.class).single();
    }

    @Test
    void editorsPublishTheSpexPagesGivenOrEveryUnpublishedOne() {
        final String first = createSpex("1984", "Lasse-Maja", null);
        final String second = createSpex("1985", "Napoleon", null);
        final String third = createSpex("1986", "Victoria", null);
        final String retired = createSpex("1987", "Gustav Vasa", null);

        publish(second);
        graphQl(ADMIN).document("mutation($s: ID!) { baseDataRetire(kind: SPEX, id: $s, retired: true) }").variable("s", retired).execute()
                .path("baseDataRetire").hasValue();

        expectError(graphQl(AUTHOR).document("mutation { spexPagesPublish }").execute(), "FORBIDDEN");
        graphQl(EDITOR).document("mutation($ids: [ID!]) { spexPagesPublish(spexIds: $ids) }").variable("ids", java.util.List.of(first, second))
                .execute().path("spexPagesPublish").entity(Integer.class).isEqualTo(1);
        graphQl(EDITOR).document("mutation { spexPagesPublish }").execute().path("spexPagesPublish").entity(Integer.class).isEqualTo(1);
        graphQl(EDITOR).document("mutation { spexPagesPublish }").execute().path("spexPagesPublish").entity(Integer.class).isEqualTo(0);

        graphQl(null).document("query { spexAll(includeRetired: true) { title published } }").execute()
                .path("spexAll[?(@.published == true)].title").entityList(String.class)
                .hasSize(3).contains("Lasse-Maja", "Napoleon", "Victoria");
        // Each page is published as spexPageSetPublished publishes it: in the audit log, and found by visitors' searches
        assertThat(audited("PUBLISH", "SPEX_PAGE")).isEqualTo(3);
        await().untilAsserted(() -> graphQl(null).document("{ search(q: \"victoria\") { title } }").execute()
                .path("search[*].title").entityList(String.class).contains("Victoria (1986)"));
    }

    @Test
    void authorsPublishTheArticlesGivenOrEveryUnpublishedOneOutsideTheTrash() {
        final String first = article("Västen");
        final String second = article("Adrianpokalen");
        final String trashed = article("Gamla regler");

        graphQl(AUTHOR).document("mutation($id: ID!) { articleTrash(id: $id) }").variable("id", trashed).execute().path("articleTrash").hasValue();

        expectError(graphQl(MEMBER).document("mutation { articlesPublish }").execute(), "FORBIDDEN");
        graphQl(AUTHOR).document("mutation($ids: [ID!]) { articlesPublish(ids: $ids) }").variable("ids", java.util.List.of(first))
                .execute().path("articlesPublish").entity(Integer.class).isEqualTo(1);
        graphQl(AUTHOR).document("mutation { articlesPublish }").execute().path("articlesPublish").entity(Integer.class).isEqualTo(1);
        graphQl(AUTHOR).document("mutation { articlesPublish }").execute().path("articlesPublish").entity(Integer.class).isEqualTo(0);

        graphQl(null).document("query { articles { title } }").execute()
                .path("articles[*].title").entityList(String.class).hasSize(2).contains("Adrianpokalen", "Västen");
        assertThat(audited("PUBLISH", "ARTICLE")).isEqualTo(2);
    }

    private String article(final String title) {
        return graphQl(MEMBER).document("mutation($t: String!) { articleCreate(input: {title: $t, body: \"Text\", visibility: PUBLIC}) { id } }")
                .variable("t", title).execute().path("articleCreate.id").entity(String.class).get();
    }
}
