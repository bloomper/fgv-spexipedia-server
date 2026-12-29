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

package nu.fgv.spexipedia.server.article;

import nu.fgv.spexipedia.server.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.graphql.test.tester.GraphQlTester;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Articles (4.5 of the spec): every logged-in user writes, authors publish, members' articles stay with members, and
 * unpublished ones with their writers and authors.
 */
class ArticleIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private PlatformTransactionManager transactionManager;

    private String create(final String user, final String title, final String visibility) {
        return graphQl(user).document("mutation($t: String!, $v: Visibility!) { articleCreate(input: {title: $t, body: \"Text <script>x</script>\", visibility: $v}) { id published } }")
                .variable("t", title).variable("v", visibility).execute()
                .path("articleCreate.published").entity(Boolean.class).isEqualTo(false)
                .path("articleCreate.id").entity(String.class).get();
    }

    @Test
    void membersWriteAuthorsPublishAndVisitorsReadPublishedPublicOnes() {
        final String article = create(MEMBER, "Ölrepet", "PUBLIC");
        final String members = create(MEMBER, "Anekdot", "MEMBERS");

        graphQl(null).document("query($id: ID!) { article(id: $id) { title } }").variable("id", article).execute().path("article").valueIsNull();
        expectError(graphQl(MEMBER).document("mutation($id: ID!) { articleSetPublished(id: $id, published: true) { published } }")
                .variable("id", article).execute(), "FORBIDDEN");
        graphQl(AUTHOR).document("mutation($id: ID!) { articleSetPublished(id: $id, published: true) { published } }")
                .variable("id", article).execute().path("articleSetPublished.published").entity(Boolean.class).isEqualTo(true);
        graphQl(AUTHOR).document("mutation($id: ID!) { articleSetPublished(id: $id, published: true) { published } }")
                .variable("id", members).execute().path("articleSetPublished.published").entity(Boolean.class).isEqualTo(true);

        graphQl(null).document("query($id: ID!) { article(id: $id) { title html } }").variable("id", article).execute()
                .path("article.title").entity(String.class).isEqualTo("Ölrepet")
                .path("article.html").entity(String.class).satisfies(html -> assertThat(html).doesNotContain("<script>"));
        graphQl(null).document("query($id: ID!) { article(id: $id) { title } }").variable("id", members).execute().path("article").valueIsNull();
        graphQl(MEMBER).document("query($id: ID!) { article(id: $id) { title } }").variable("id", members).execute()
                .path("article.title").entity(String.class).isEqualTo("Anekdot");
    }

    @Test
    void anUnpublishedArticleIsReadOnlyByItsWritersAndAuthors() {
        final String article = create(MEMBER, "Utkast om repslagarbanan", "PUBLIC");
        final String read = "query($id: ID!) { article(id: $id) { title } }";
        final String list = "{ articles { title } }";

        graphQl(MEMBER).document(read).variable("id", article).execute().path("article.title").entity(String.class).isEqualTo("Utkast om repslagarbanan");
        graphQl(AUTHOR).document(read).variable("id", article).execute().path("article.title").entity(String.class).isEqualTo("Utkast om repslagarbanan");
        graphQl(OTHER_MEMBER).document(read).variable("id", article).execute().path("article").valueIsNull();
        graphQl(OTHER_MEMBER).document(list).execute().path("articles[*].title").entityList(String.class)
                .satisfies(titles -> assertThat(titles).doesNotContain("Utkast om repslagarbanan"));
        graphQl(MEMBER).document(list).execute().path("articles[*].title").entityList(String.class)
                .satisfies(titles -> assertThat(titles).contains("Utkast om repslagarbanan"));
        await().untilAsserted(() -> graphQl(MEMBER).document("{ search(q: \"repslagarbanan\") { title } }").execute()
                .path("search[*].title").entityList(String.class).contains("Utkast om repslagarbanan"));
        graphQl(OTHER_MEMBER).document("{ search(q: \"repslagarbanan\") { title } }").execute().path("search").entityList(Object.class).hasSize(0);
        graphQl(null).document("{ search(q: \"repslagarbanan\") { title } }").execute().path("search").entityList(Object.class).hasSize(0);
        expectError(graphQl(OTHER_MEMBER).document("mutation($id: ID!) { articleUpdate(id: $id, input: {title: \"X\", body: \"Y\", visibility: PUBLIC}) { id } }")
                .variable("id", article).execute(), "NOT_FOUND");

        // Once published, every member reads it
        graphQl(AUTHOR).document("mutation($id: ID!) { articleSetPublished(id: $id, published: true) { published } }")
                .variable("id", article).execute().path("articleSetPublished.published").entity(Boolean.class).isEqualTo(true);
        graphQl(OTHER_MEMBER).document(read).variable("id", article).execute().path("article.title").entity(String.class).isEqualTo("Utkast om repslagarbanan");
    }

    @Test
    void savingOverSomeoneElsesNewerRevisionIsRefused() {
        final String article = create(MEMBER, "Spexikon", "PUBLIC");
        final String base = graphQl(MEMBER).document("query($id: ID!) { article(id: $id) { revision { id } } }").variable("id", article).execute()
                .path("article.revision.id").entity(String.class).get();
        final String update = "mutation($id: ID!, $b: ID, $body: String!) { articleUpdate(id: $id, baseRevisionId: $b, input: {title: \"Spexikon\", body: $body, visibility: PUBLIC}) { body } }";

        graphQl(EDITOR).document(update).variable("id", article).variable("b", base).variable("body", "Ny").execute()
                .path("articleUpdate.body").entity(String.class).isEqualTo("Ny");
        expectError(graphQl(MEMBER).document(update).variable("id", article).variable("b", base).variable("body", "Min").execute(), "CONFLICT");
    }

    @Test
    void aHiddenRevisionsTextIsShownOnlyToAuthors() {
        final String article = create(MEMBER, "Kulissen", "PUBLIC");
        final String revision = latestRevision(article);

        write(article, "Kulissen", "Ny text");

        expectError(graphQl(MEMBER).document("mutation($id: ID!) { revisionSetHidden(id: $id, hidden: true) { hidden } }")
                .variable("id", revision).execute(), "FORBIDDEN");
        graphQl(AUTHOR).document("mutation($id: ID!) { revisionSetHidden(id: $id, hidden: true) { hidden } }")
                .variable("id", revision).execute().path("revisionSetHidden.hidden").entity(Boolean.class).isEqualTo(true);
        graphQl(MEMBER).document("query($id: ID!) { article(id: $id) { history { hidden body authorName } } }").variable("id", article).execute()
                .path("article.history[0].body").entity(String.class).isEqualTo("Ny text")
                .path("article.history[1].hidden").entity(Boolean.class).isEqualTo(true)
                .path("article.history[1].body").valueIsNull()
                .path("article.history[1].authorName").valueIsNull();
        graphQl(MEMBER).document("query($id: ID!) { revision(id: $id) { hidden body } }").variable("id", revision).execute()
                .path("revision.hidden").entity(Boolean.class).isEqualTo(true)
                .path("revision.body").valueIsNull();
        graphQl(AUTHOR).document("query($id: ID!) { article(id: $id) { history { body authorName } } }").variable("id", article).execute()
                .path("article.history[1].body").entity(String.class).isEqualTo("Text <script>x</script>")
                .path("article.history[1].authorName").entity(String.class).isEqualTo("Lisa Test");
    }

    private static final String HIDE = "mutation($id: ID!, $h: Boolean!) { revisionSetHidden(id: $id, hidden: $h) { hidden } }";
    private static final String RESTORE = "mutation($id: ID!, $r: ID!) { articleRestore(id: $id, revisionId: $r) { body } }";

    private String latestRevision(final String article) {
        return graphQl(AUTHOR).document("query($id: ID!) { article(id: $id) { revision { id } } }").variable("id", article).execute()
                .path("article.revision.id").entity(String.class).get();
    }

    private void write(final String article, final String title, final String body) {
        graphQl(AUTHOR).document("mutation($id: ID!, $t: String!, $b: String!) { articleUpdate(id: $id, input: {title: $t, body: $b}) { id } }")
                .variable("id", article).variable("t", title).variable("b", body).execute().path("articleUpdate.id").hasValue();
    }

    @Test
    void aTextTheArticleStillShowsIsNotHidden() {
        final String article = create(MEMBER, "Souffleurluckan", "PUBLIC");
        final String created = latestRevision(article);

        expectError(graphQl(AUTHOR).document(HIDE).variable("id", created).variable("h", true).execute(), "BAD_REQUEST");
        // A new title only: the earlier revision has the text the article shows
        write(article, "Sufflörluckan", "Text <script>x</script>");
        expectError(graphQl(AUTHOR).document(HIDE).variable("id", created).variable("h", true).execute(), "BAD_REQUEST");

        write(article, "Sufflörluckan", "Med bergsprängaren");

        final String named = latestRevision(article);

        write(article, "Sufflörluckan", "Utan namn");
        graphQl(AUTHOR).document(HIDE).variable("id", named).variable("h", true).execute().path("revisionSetHidden.hidden").entity(Boolean.class).isEqualTo(true);
        graphQl(AUTHOR).document("mutation($id: ID!) { articleSetPublished(id: $id, published: true) { published } }")
                .variable("id", article).execute().path("articleSetPublished.published").hasValue();
        graphQl(null).document("query($id: ID!) { article(id: $id) { body } }").variable("id", article).execute()
                .path("article.body").entity(String.class).isEqualTo("Utan namn");

        // Not found by search, by anyone, once the index has caught up
        for (final String user : new String[]{null, MEMBER, AUTHOR}) {
            await().untilAsserted(() -> {
                graphQl(user).document("{ search(q: \"sufflörluckan\") { title } }").execute().path("search").entityList(Object.class).hasSize(1);
                graphQl(user).document("{ search(q: \"bergsprängaren\") { title } }").execute().path("search").entityList(Object.class).hasSize(0);
            });
        }

        // Restoring it would show the text again: an author shows the revision first
        for (final String user : List.of(MEMBER, AUTHOR)) {
            expectError(graphQl(user).document(RESTORE).variable("id", article).variable("r", named).execute(), "BAD_REQUEST");
        }
        graphQl(AUTHOR).document(HIDE).variable("id", named).variable("h", false).execute().path("revisionSetHidden.hidden").entity(Boolean.class).isEqualTo(false);
        graphQl(MEMBER).document(RESTORE).variable("id", article).variable("r", named).execute().path("articleRestore.body").entity(String.class).isEqualTo("Med bergsprängaren");
        expectError(graphQl(AUTHOR).document(HIDE).variable("id", named).variable("h", true).execute(), "BAD_REQUEST");
    }

    @Test
    void hidingWaitsForARestoreOfTheSameRevisionAndIsThenRefused() throws Exception {
        final String article = create(MEMBER, "Ridån", "PUBLIC");
        final String created = latestRevision(article);

        write(article, "Ridån", "Ny text");

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            final Future<GraphQlTester.Response> hide = new TransactionTemplate(transactionManager).execute(_ -> {
                // What a restore does: it holds the revision, and saves its text as the latest
                jdbcClient.sql("SELECT id FROM revision WHERE uuid = :id FOR UPDATE").param("id", created).query(Long.class).single();
                jdbcClient.sql("""
                                INSERT INTO revision (uuid, target, target_id, title, body, author, created_at)
                                SELECT UUID(), target, target_id, title, body, author, NOW(6) FROM revision WHERE uuid = :id""")
                        .param("id", created).update();

                final Future<GraphQlTester.Response> waiting = executor.submit(
                        () -> graphQl(AUTHOR).document(HIDE).variable("id", created).variable("h", true).execute());

                assertThatThrownBy(() -> waiting.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return waiting;
            });

            expectError(hide.get(30, TimeUnit.SECONDS), "BAD_REQUEST");
        }
        assertThat(jdbcClient.sql("SELECT COUNT(*) FROM revision WHERE hidden = 1").query(Integer.class).single()).isZero();
    }

    @Test
    void visitorsReadOnlyThePublishedTextAndMembersTheRevisionsBehindIt() {
        final String article = create(MEMBER, "Sångboken", "MEMBERS");
        final String update = "mutation($id: ID!) { articleUpdate(id: $id, input: {title: \"Sångboken\", body: \"Utan namn\", visibility: PUBLIC}) { id } }";
        final String latest = "query($id: ID!) { article(id: $id) { body revision { id previousId } } }";
        final String read = "query($id: ID!) { revision(id: $id) { body targetTitle comment } }";

        graphQl(MEMBER).document(update).variable("id", article).execute().path("articleUpdate.id").hasValue();
        graphQl(AUTHOR).document("mutation($id: ID!) { articleSetPublished(id: $id, published: true) { published } }")
                .variable("id", article).execute().path("articleSetPublished.published").hasValue();

        final String current = graphQl(OTHER_MEMBER).document(latest).variable("id", article).execute()
                .path("article.revision.id").entity(String.class).get();
        final String removed = graphQl(OTHER_MEMBER).document(latest).variable("id", article).execute()
                .path("article.revision.previousId").entity(String.class).get();

        graphQl(null).document(latest).variable("id", article).execute()
                .path("article.body").entity(String.class).isEqualTo("Utan namn")
                .path("article.revision").valueIsNull();
        for (final String revision : List.of(current, removed)) {
            expectError(graphQl(null).document(read).variable("id", revision).execute(), "UNAUTHORIZED");
        }
        expectError(graphQl(null).document("query($id: ID!) { article(id: $id) { history { id } } }").variable("id", article).execute(), "UNAUTHORIZED");
        graphQl(OTHER_MEMBER).document(read).variable("id", removed).execute()
                .path("revision.body").entity(String.class).isEqualTo("Text <script>x</script>");

        // An unpublished article's revisions are read by those who read the article
        graphQl(AUTHOR).document("mutation($id: ID!) { articleSetPublished(id: $id, published: false) { published } }")
                .variable("id", article).execute().path("articleSetPublished.published").hasValue();
        graphQl(OTHER_MEMBER).document(read).variable("id", removed).execute().path("revision").valueIsNull();
        graphQl(MEMBER).document(read).variable("id", removed).execute().path("revision.body").hasValue();
    }

    @Test
    void onlyAuthorsChangeWhoMayReadAPublishedArticle() {
        final String article = create(MEMBER, "Anekdot om sufflösen", "PUBLIC");
        final String update = "mutation($id: ID!, $b: String!, $v: Visibility) { articleUpdate(id: $id, input: {title: \"Anekdot om sufflösen\", body: $b, visibility: $v}) { visibility } }";
        final String keep = "mutation($id: ID!, $b: String!) { articleUpdate(id: $id, input: {title: \"Anekdot om sufflösen\", body: $b}) { body visibility } }";

        // The writer of an unpublished one chooses; an author publishes it
        graphQl(MEMBER).document(update).variable("id", article).variable("b", "Ett").variable("v", "MEMBERS").execute()
                .path("articleUpdate.visibility").entity(String.class).isEqualTo("MEMBERS");
        graphQl(AUTHOR).document("mutation($id: ID!) { articleSetPublished(id: $id, published: true) { published } }")
                .variable("id", article).execute().path("articleSetPublished.published").hasValue();

        // A member changes the text, with the visibility left out or as it is, but not who may read it
        expectError(graphQl(MEMBER).document(update).variable("id", article).variable("b", "Två").variable("v", "PUBLIC").execute(), "FORBIDDEN");
        graphQl(null).document("query($id: ID!) { article(id: $id) { title } }").variable("id", article).execute().path("article").valueIsNull();
        graphQl(OTHER_MEMBER).document(keep).variable("id", article).variable("b", "Två").execute()
                .path("articleUpdate.body").entity(String.class).isEqualTo("Två")
                .path("articleUpdate.visibility").entity(String.class).isEqualTo("MEMBERS");
        graphQl(MEMBER).document(update).variable("id", article).variable("b", "Tre").variable("v", "MEMBERS").execute()
                .path("articleUpdate.visibility").entity(String.class).isEqualTo("MEMBERS");

        // An author does, and only that is in the audit log when nothing else changed
        final List<String> before = actions(article);

        graphQl(AUTHOR).document(update).variable("id", article).variable("b", "Tre").variable("v", "PUBLIC").execute()
                .path("articleUpdate.visibility").entity(String.class).isEqualTo("PUBLIC");
        assertThat(actions(article)).hasSize(before.size() + 1).endsWith("VISIBILITY");
        graphQl(null).document("query($id: ID!) { article(id: $id) { title } }").variable("id", article).execute().path("article.title").hasValue();
        expectError(graphQl(MEMBER).document(update).variable("id", article).variable("b", "Tre").variable("v", "MEMBERS").execute(), "FORBIDDEN");

        // With the text, both are; restoring an earlier text leaves the visibility
        graphQl(AUTHOR).document(update).variable("id", article).variable("b", "Fyra").variable("v", "MEMBERS").execute().path("articleUpdate.visibility").hasValue();
        assertThat(actions(article)).endsWith("VISIBILITY", "UPDATE");
        assertThat(jdbcClient.sql("SELECT summary FROM audit_entry WHERE action = 'VISIBILITY' ORDER BY id DESC LIMIT 1").query(String.class).single())
                .contains("audit.article.visibility.members");

        final String earlier = graphQl(MEMBER).document("query($id: ID!) { article(id: $id) { revision { previousId } } }").variable("id", article)
                .execute().path("article.revision.previousId").entity(String.class).get();

        graphQl(MEMBER).document("mutation($id: ID!, $r: ID!) { articleRestore(id: $id, revisionId: $r) { body visibility } }")
                .variable("id", article).variable("r", earlier).execute()
                .path("articleRestore.body").entity(String.class).isEqualTo("Tre")
                .path("articleRestore.visibility").entity(String.class).isEqualTo("MEMBERS");
    }

    private List<String> actions(final String article) {
        return jdbcClient.sql("SELECT action FROM audit_entry WHERE entity_id = :id ORDER BY id").param("id", article).query(String.class).list();
    }

    @Test
    void aNewArticleSaysWhoMayReadIt() {
        expectError(graphQl(MEMBER).document("mutation { articleCreate(input: {title: \"Utan\", body: \"x\"}) { id } }").execute(), "BAD_REQUEST");
    }

    @Test
    void othersSeeWhoIsEditingByName() {
        final String article = create(MEMBER, "Repetitionerna", "PUBLIC");
        final String editingBy = "query($id: ID!) { article(id: $id) { editingBy } }";

        graphQl(MEMBER).document("mutation($id: ID!) { articleEditing(id: $id) { id } }").variable("id", article).execute()
                .path("articleEditing.id").hasValue();
        graphQl(AUTHOR).document(editingBy).variable("id", article).execute()
                .path("article.editingBy").entityList(String.class).containsExactly("Lisa Test");
        graphQl(MEMBER).document(editingBy).variable("id", article).execute()
                .path("article.editingBy").entityList(String.class).hasSize(0);
    }

    @Test
    void thePreviewAndThePagesTextsAreRenderedAsArticlesAre() {
        final String article = create(MEMBER, "Spexets traditioner", "PUBLIC");

        graphQl(AUTHOR).document("mutation($id: ID!) { articleSetPublished(id: $id, published: true) { published } }")
                .variable("id", article).execute().path("articleSetPublished.published").hasValue();
        expectError(graphQl(null).document("{ markdownPreview(markdown: \"*x*\") }").execute(), "UNAUTHORIZED");
        graphQl(MEMBER).document("query($m: String!) { markdownPreview(markdown: $m) }")
                .variable("m", "Se [[Spexets traditioner]] och *mer* <script>x</script>").execute()
                .path("markdownPreview").entity(String.class).satisfies(html -> assertThat(html)
                        .contains("<em>mer</em>").contains("/articles/").doesNotContain("<script>"));

        final String spex = createSpex("1984", "Lasse-Maja", null);

        graphQl(AUTHOR).document("mutation($s: ID!) { spexPageUpdate(spexId: $s, input: {description: \"**Fet** text\", synopsis: \"\"}) { descriptionHtml synopsisHtml } }")
                .variable("s", spex).execute()
                .path("spexPageUpdate.descriptionHtml").entity(String.class).satisfies(html -> assertThat(html).contains("<strong>Fet</strong>"))
                .path("spexPageUpdate.synopsisHtml").valueIsNull();
    }
}
