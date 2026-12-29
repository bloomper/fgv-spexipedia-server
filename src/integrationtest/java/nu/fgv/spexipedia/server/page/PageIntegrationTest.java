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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

/**
 * Spex pages: texts with revisions (4.5), revivals (5.6) and people from Spexregister (5.3).
 */
class PageIntegrationTest extends AbstractIntegrationTest {

    private static final String SPEXARE = "00000000-0000-7000-a000-000000000001";

    @Test
    void authorsWriteTextsAndSavingOverANewerRevisionIsRefused() {
        final String spex = createSpex("1984", "Lasse-Maja", null);
        final String first = graphQl(AUTHOR).document("""
                        mutation($s: ID!) { spexPageUpdate(spexId: $s, input: {introduction: "Första"}) { revisionIds { introduction } } }""")
                .variable("s", spex).execute().path("spexPageUpdate.revisionIds.introduction").entity(String.class).get();

        graphQl(EDITOR).document("""
                        mutation($s: ID!, $b: ID) { spexPageUpdate(spexId: $s, input: {introduction: "Andra", baseRevisionIds: {introduction: $b}}) { introduction } }""")
                .variable("s", spex).variable("b", first).execute().path("spexPageUpdate.introduction").entity(String.class).isEqualTo("Andra");
        expectError(graphQl(AUTHOR).document("""
                        mutation($s: ID!, $b: ID) { spexPageUpdate(spexId: $s, input: {introduction: "Tredje", baseRevisionIds: {introduction: $b}}) { introduction } }""")
                .variable("s", spex).variable("b", first).execute(), "CONFLICT");
        expectError(graphQl(MEMBER).document("mutation($s: ID!) { spexPageUpdate(spexId: $s, input: {introduction: \"x\"}) { introduction } }")
                .variable("s", spex).execute(), "FORBIDDEN");
        graphQl(AUTHOR).document("query($s: ID!) { spex(id: $s) { page { history { body authorName } } } }").variable("s", spex).execute()
                .path("spex.page.history[*].body").entityList(String.class).containsExactly("Andra", "Första")
                .path("spex.page.history[0].authorName").entity(String.class).isEqualTo("Erik Test");
    }

    @Test
    void thePagesRevisionsAreForMembersAndUnpublishedPagesForAuthors() {
        final String spex = createSpex("1984", "Lasse-Maja", null);
        final String write = "mutation($s: ID!, $t: String!) { spexPageUpdate(spexId: $s, input: {synopsis: $t}) { revisionIds { synopsis } } }";
        final String first = graphQl(AUTHOR).document(write).variable("s", spex).variable("t", "Med ett namn").execute()
                .path("spexPageUpdate.revisionIds.synopsis").entity(String.class).get();
        final String ids = "query($s: ID!) { spex(id: $s) { page { synopsis revisionIds { synopsis } } } }";
        final String read = "query($id: ID!) { revision(id: $id) { body } }";

        graphQl(AUTHOR).document(write).variable("s", spex).variable("t", "Utan namn").execute().path("spexPageUpdate.revisionIds.synopsis").hasValue();
        graphQl(MEMBER).document(read).variable("id", first).execute().path("revision").valueIsNull();
        publish(spex);

        graphQl(null).document(ids).variable("s", spex).execute()
                .path("spex.page.synopsis").entity(String.class).isEqualTo("Utan namn")
                .path("spex.page.revisionIds.synopsis").valueIsNull();
        expectError(graphQl(null).document(read).variable("id", first).execute(), "UNAUTHORIZED");
        expectError(graphQl(null).document("query($s: ID!) { spex(id: $s) { page { history { body } } } }").variable("s", spex).execute(), "UNAUTHORIZED");
        graphQl(MEMBER).document(ids).variable("s", spex).execute().path("spex.page.revisionIds.synopsis").hasValue();
        graphQl(MEMBER).document(read).variable("id", first).execute().path("revision.body").entity(String.class).isEqualTo("Med ett namn");
    }

    @Test
    void aTextThePageStillShowsIsNotHiddenEachTextForItself() {
        final String spex = createSpex("1984", "Lasse-Maja", null);
        final String write = "mutation($s: ID!, $i: String, $t: String) { spexPageUpdate(spexId: $s, input: {introduction: $i, synopsis: $t}) { revisionIds { introduction synopsis } } }";
        final String hide = "mutation($id: ID!) { revisionSetHidden(id: $id, hidden: true) { hidden } }";
        final var first = graphQl(AUTHOR).document(write).variable("s", spex).variable("i", "Om spexet").variable("t", "Med ett namn").execute();
        final String introduction = first.path("spexPageUpdate.revisionIds.introduction").entity(String.class).get();
        final String synopsis = first.path("spexPageUpdate.revisionIds.synopsis").entity(String.class).get();

        expectError(graphQl(AUTHOR).document(hide).variable("id", synopsis).execute(), "BAD_REQUEST");
        // Only the synopsis changes: the introduction is still on the page
        graphQl(AUTHOR).document(write).variable("s", spex).variable("i", "Om spexet").variable("t", "Utan namn").execute()
                .path("spexPageUpdate.revisionIds.synopsis").hasValue();
        graphQl(AUTHOR).document(hide).variable("id", synopsis).execute().path("revisionSetHidden.hidden").entity(Boolean.class).isEqualTo(true);
        expectError(graphQl(AUTHOR).document(hide).variable("id", introduction).execute(), "BAD_REQUEST");
        publish(spex);
        graphQl(MEMBER).document("query($s: ID!) { spex(id: $s) { page { synopsis history { body } } } }").variable("s", spex).execute()
                .path("spex.page.synopsis").entity(String.class).isEqualTo("Utan namn")
                .path("spex.page.history[*].body").entityList(String.class).doesNotContain("Med ett namn");
    }

    @Test
    void aRevivalShowsItsParentsPageWithItsChanges() {
        final String spex = createSpex("1984", "Lasse-Maja", null);
        final String cut = createCharacter(spex, "Narren");

        createCharacter(spex, "Lasse-Maja");
        graphQl(AUTHOR).document("mutation($s: ID!) { spexPageUpdate(spexId: $s, input: {introduction: \"Om Lasse-Maja\"}) { introduction } }")
                .variable("s", spex).execute().path("spexPageUpdate.introduction").hasValue();

        final String revival = graphQl(EDITOR).document("mutation($p: ID!) { spexRevivalCreate(parentId: $p, year: \"2013\") { id } }")
                .variable("p", spex).execute().path("spexRevivalCreate.id").entity(String.class).get();

        createCharacter(revival, "Turisten");
        graphQl(EDITOR).document("mutation($r: ID!, $c: ID!) { revivalSetChanges(revivalId: $r, kind: CHARACTER, changes: [{recordId: $c, cut: true}]) { id } }")
                .variable("r", revival).variable("c", cut).execute().path("revivalSetChanges.id").hasValue();
        publish(revival);

        graphQl(null).document("query($r: ID!) { spex(id: $r) { title page { introduction } characters { name } } }").variable("r", revival).execute()
                .path("spex.title").entity(String.class).isEqualTo("Lasse-Maja")
                .path("spex.page.introduction").entity(String.class).isEqualTo("Om Lasse-Maja")
                .path("spex.characters[*].name").entityList(String.class).containsExactly("Lasse-Maja", "Turisten");
    }

    @Test
    void aRebusMayBeSolvedInWordsAndARevivalShowsItsOriginalsSolutionUntilItHasItsOwn() {
        final String spex = createSpex("1985", "Olof Skötkonung", null);
        final String set = "mutation($s: ID!, $t: String) { spexPageSetRebus(spexId: $s, solutionText: $t) { rebusSolution { id } rebusSolutionText } }";
        final String read = "query($s: ID!) { spex(id: $s) { page { rebusSolutionText } } }";

        graphQl(AUTHOR).document(set).variable("s", spex).variable("t", " Anckarström sköt konungen ").execute()
                .path("spexPageSetRebus.rebusSolution").valueIsNull()
                .path("spexPageSetRebus.rebusSolutionText").entity(String.class).isEqualTo("Anckarström sköt konungen");
        graphQl(AUTHOR).document("query($s: ID!) { spex(id: $s) { completeness { sections { items { item filled } } } } }").variable("s", spex).execute()
                .path("spex.completeness.sections[*].items[?(@.item == 'REBUS_SOLUTION')].filled").entityList(Double.class).containsExactly(1.0);

        final String revival = graphQl(EDITOR).document("mutation($p: ID!) { spexRevivalCreate(parentId: $p, year: \"2013\") { id } }")
                .variable("p", spex).execute().path("spexRevivalCreate.id").entity(String.class).get();

        graphQl(AUTHOR).document(read).variable("s", revival).execute()
                .path("spex.page.rebusSolutionText").entity(String.class).isEqualTo("Anckarström sköt konungen");
        graphQl(AUTHOR).document(set).variable("s", revival).variable("t", "En egen").execute();
        graphQl(AUTHOR).document(read).variable("s", revival).execute()
                .path("spex.page.rebusSolutionText").entity(String.class).isEqualTo("En egen");
        graphQl(AUTHOR).document(set).variable("s", spex).variable("t", "  ").execute()
                .path("spexPageSetRebus.rebusSolutionText").valueIsNull();
    }

    @Test
    void performancesVenuesAndToursAreTheProductionsOwnAndNyuppsattningSetsARevivals() {
        final String spex = createSpex("1984", "Lasse-Maja", null);
        final String set = """
                mutation($s: ID!, $i: PerformancesInput!) { spexPageSetPerformances(spexId: $s, input: $i) { performances venues
                    tours { place from to performances note } } }""";

        graphQl(AUTHOR).document(set).variable("s", spex).variable("i", Map.of("performances", 15,
                        "venues", List.of(" Kårhuset ", "", "Stenhammarsalen", "Kårhuset"),
                        "tours", List.of(Map.of("place", "Helsingfors", "from", "1984-05", "to", "1984-05-12", "performances", 3,
                                "note", "Med Akademiska Spexet"))))
                .execute()
                .path("spexPageSetPerformances.performances").entity(Integer.class).isEqualTo(15)
                .path("spexPageSetPerformances.venues").entityList(String.class).containsExactly("Kårhuset", "Stenhammarsalen")
                .path("spexPageSetPerformances.tours[0].place").entity(String.class).isEqualTo("Helsingfors")
                .path("spexPageSetPerformances.tours[0].to").entity(String.class).isEqualTo("1984-05-12");
        // A tour cannot end before it starts; members do not write pages
        expectError(graphQl(AUTHOR).document(set).variable("s", spex).variable("i", Map.of("venues", List.of(),
                "tours", List.of(Map.of("place", "Oslo", "from", "1984-06", "to", "1984-05-30")))).execute(), "BAD_REQUEST");
        expectError(graphQl(MEMBER).document(set).variable("s", spex).variable("i", Map.of("venues", List.of(), "tours", List.of()))
                .execute(), "FORBIDDEN");

        // A revival shows its original's facts, but never its performances, venues or tours
        final String revival = graphQl(EDITOR).document("mutation($p: ID!) { spexRevivalCreate(parentId: $p, year: \"2013\") { id } }")
                .variable("p", spex).execute().path("spexRevivalCreate.id").entity(String.class).get();
        final String page = "query($s: ID!) { spex(id: $s) { page { premiere performances venues tours { place } } } }";

        graphQl(AUTHOR).document(page).variable("s", revival).execute()
                .path("spex.page.performances").valueIsNull()
                .path("spex.page.venues").entityList(String.class).hasSize(0)
                .path("spex.page.tours").entityList(Object.class).hasSize(0);

        // Nyuppsättning sets a revival's premiere, venues and number when it is closed; the tours stay
        final String fromRevival = """
                mutation($s: ID!) { spexRevivalSetPerformances(spexId: $s, premiere: "2013-04-18", venues: ["Lisebergsteatern"], performances: 4) {
                    premiere } }""";

        graphQl(AUTHOR).document(set).variable("s", revival).variable("i", Map.of("performances", 1, "venues", List.of("Kårhuset"),
                "tours", List.of(Map.of("place", "Borås")))).execute().path("spexPageSetPerformances.performances").hasValue();
        graphQlWithToken(serviceToken("fgv-revival-service")).document(fromRevival).variable("s", revival).execute()
                .path("spexRevivalSetPerformances.premiere").entity(String.class).isEqualTo("2013-04-18");
        graphQl(AUTHOR).document(page).variable("s", revival).execute()
                .path("spex.page.premiere").entity(String.class).isEqualTo("2013-04-18")
                .path("spex.page.performances").entity(Integer.class).isEqualTo(4)
                .path("spex.page.venues").entityList(String.class).containsExactly("Lisebergsteatern")
                .path("spex.page.tours[*].place").entityList(String.class).containsExactly("Borås");
        // Only for revivals, and not for authors
        expectError(graphQlWithToken(serviceToken("fgv-revival-service")).document(fromRevival).variable("s", spex).execute(), "BAD_REQUEST");
        expectError(graphQl(AUTHOR).document(fromRevival).variable("s", revival).execute(), "FORBIDDEN");
    }

    @Test
    void authorsSeeHowMuchOfAPageIsFilledInAndARevivalIsMeasuredByItsOwn() {
        final String spex = createSpex("1984", "Lasse-Maja", null);

        createCharacter(spex, "Narren");
        graphQl(AUTHOR).document("mutation($s: ID!) { spexPageUpdate(spexId: $s, input: {introduction: \"Om Lasse-Maja\", synopsis: \"  \"}) { introduction } }")
                .variable("s", spex).execute().path("spexPageUpdate.introduction").hasValue();

        final String revival = graphQl(EDITOR).document("mutation($p: ID!) { spexRevivalCreate(parentId: $p, year: \"2013\") { id } }")
                .variable("p", spex).execute().path("spexRevivalCreate.id").entity(String.class).get();
        final String query = "query($s: ID!) { spex(id: $s) { completeness { share sections { section share items { item filled } } } } }";

        graphQl(AUTHOR).document(query).variable("s", spex).execute()
                .path("spex.completeness.sections[*].section").entityList(String.class)
                .containsExactly("BASE", "TEXTS", "FACTS", "PERFORMANCES", "MEDIA", "CHARACTERS", "SCENES", "NUMBERS")
                .path("spex.completeness.sections[1].share").entity(Double.class).isEqualTo(1.0 / 7)
                .path("spex.completeness.sections[5].items[*].filled").entityList(Double.class).containsExactly(1.0, 0.0, 0.0);
        // The revival's page shows the original's introduction, but it has nothing of its own
        graphQl(AUTHOR).document(query).variable("s", revival).execute()
                .path("spex.completeness.sections[*].section").entityList(String.class)
                .containsExactly("BASE", "TEXTS", "FACTS", "PERFORMANCES", "MEDIA")
                .path("spex.completeness.share").entity(Double.class).isEqualTo(0.0);
        graphQl(MEMBER).document(query).variable("s", spex).execute().path("spex.completeness").valueIsNull();
    }

    @Test
    void visitorsSeeNicknamesAndSpexregisterIsNotAskedForTheirNames() {
        final String spex = createSpex("1984", "Lasse-Maja", null);

        publish(spex);
        graphQl(AUTHOR).document("mutation($s: ID!, $p: ID) { spexPageUpdate(spexId: $s, input: {vestWornBy: {spexareId: $p}}) { premiere } }")
                .variable("s", spex).variable("p", SPEXARE).execute().path("spexPageUpdate").hasValue();
        WIREMOCK.stubFor(post(urlEqualTo("/spexregister/graphql")).withRequestBody(matchingJsonPath("$.variables.names", equalTo("false")))
                .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""
                        {"data": {"spexipediaSpexare": [{"id": "%s", "nickname": "Basen", "name": null, "firstName": null, "lastName": null}]}}""".formatted(SPEXARE))));
        WIREMOCK.stubFor(post(urlEqualTo("/spexregister/graphql")).withRequestBody(matchingJsonPath("$.variables.names", equalTo("true")))
                .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""
                        {"data": {"spexipediaSpexare": [{"id": "%s", "nickname": "Basen", "name": "Bertil Basson", "firstName": "Bertil", "lastName": "Basson"}]}}""".formatted(SPEXARE))));

        graphQl(null).document("query($s: ID!) { spex(id: $s) { page { vestWornBy { person { id nickname name url } } } } }").variable("s", spex).execute()
                .path("spex.page.vestWornBy.person.nickname").entity(String.class).isEqualTo("Basen")
                .path("spex.page.vestWornBy.person.name").valueIsNull()
                .path("spex.page.vestWornBy.person.id").valueIsNull();
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/spexregister/graphql")).withRequestBody(matchingJsonPath("$.variables.names", equalTo("true"))));

        graphQl(MEMBER).document("query($s: ID!) { spex(id: $s) { page { vestWornBy { person { name url } } } } }").variable("s", spex).execute()
                .path("spex.page.vestWornBy.person.name").entity(String.class).isEqualTo("Bertil Basson")
                .path("spex.page.vestWornBy.person.url").entity(String.class).satisfies(url -> org.assertj.core.api.Assertions.assertThat(url).endsWith("/spexare/" + SPEXARE));
    }

    @Test
    void anUnavailableSpexregisterLeavesTheRestOfThePage() {
        final String spex = createSpex("1984", "Lasse-Maja", null);

        publish(spex);
        WIREMOCK.stubFor(post(urlEqualTo("/spexregister/graphql")).willReturn(aResponse().withStatus(503)));

        graphQl(null).document("query($s: ID!) { spex(id: $s) { title people { available board { task { name } } } } }").variable("s", spex).execute()
                .path("spex.title").entity(String.class).isEqualTo("Lasse-Maja")
                .path("spex.people.available").entity(Boolean.class).isEqualTo(false);
    }

    @Test
    void aPageShowsThePeopleOfItsOwnProductionInTheOrderTheirCategoryChose() {
        final String spex = createSpex("1984", "Lasse-Maja", null);
        final String narren = createCharacter(spex, "Narren");
        final String revival = graphQl(EDITOR).document("mutation($p: ID!) { spexRevivalCreate(parentId: $p, year: \"2013\") { id } }")
                .variable("p", spex).execute().path("spexRevivalCreate.id").entity(String.class).get();
        final String category = graphQl(EDITOR).document("mutation { taskCategoryCreate(input: {name: \"Teknik\", actorPresent: false}) { id personOrder showTitle } }")
                .execute()
                .path("taskCategoryCreate.personOrder").entity(String.class).isEqualTo("TASK_LAST_NAME")
                .path("taskCategoryCreate.showTitle").entity(Boolean.class).isEqualTo(true)
                .path("taskCategoryCreate.id").entity(String.class).get();
        final String sound = task("Ljud", category, 2);
        final String light = task("Ljus", category, 1);

        publish(spex);
        publish(revival);
        spexregisterAnswers("SpexipediaParticipants", """
                {"spexipediaParticipants": [
                  {"spexareId": "00000000-0000-7000-a000-000000000001", "nickname": "Bärtil", "name": "Bertil Ågren", "firstName": "Bertil", "lastName": "Ågren", "spexId": "%1$s", "taskIds": ["%3$s"], "characterIds": ["%5$s"]},
                  {"spexareId": "00000000-0000-7000-a000-000000000002", "nickname": "Annan", "name": "Anna Berg", "firstName": "Anna", "lastName": "Berg", "spexId": "%1$s", "taskIds": ["%3$s"], "characterIds": []},
                  {"spexareId": "00000000-0000-7000-a000-000000000003", "nickname": "Cissi", "name": "Cecilia Andersson", "firstName": "Cecilia", "lastName": "Andersson", "spexId": "%1$s", "taskIds": ["%4$s"], "characterIds": []},
                  {"spexareId": "00000000-0000-7000-a000-000000000004", "nickname": "Dadde", "name": "David Dahl", "firstName": "David", "lastName": "Dahl", "spexId": "%2$s", "taskIds": ["%3$s"], "characterIds": ["%5$s"]}
                ]}""".formatted(spex, revival, sound, light, narren));

        final String people = "query($s: ID!) { spex(id: $s) { people { tasks { spex { id } task { name } people { name } } } characters { playedBy(spexId: $s) { person { name } } } } }";

        // By task (Ljus has the lower position), then by last name: Berg before Ågren. The revival's people are its own.
        graphQl(MEMBER).document(people).variable("s", spex).execute()
                .path("spex.people.tasks[*].task.name").entityList(String.class).containsExactly("Ljus", "Ljud")
                .path("spex.people.tasks[*].spex.id").entityList(String.class).containsExactly(spex, spex)
                .path("spex.people.tasks[1].people[*].name").entityList(String.class).containsExactly("Anna Berg", "Bertil Ågren")
                .path("spex.characters[0].playedBy[*].person.name").entityList(String.class).containsExactly("Bertil Ågren");
        graphQl(MEMBER).document("query($s: ID!) { spex(id: $s) { characters { playedBy(spexId: $s) { person { firstName lastName } } } } }")
                .variable("s", spex).execute()
                .path("spex.characters[0].playedBy[0].person.firstName").entity(String.class).isEqualTo("Bertil")
                .path("spex.characters[0].playedBy[0].person.lastName").entity(String.class).isEqualTo("Ågren");
        graphQl(MEMBER).document(people).variable("s", revival).execute()
                .path("spex.people.tasks[*].task.name").entityList(String.class).containsExactly("Ljud")
                .path("spex.people.tasks[0].people[*].name").entityList(String.class).containsExactly("David Dahl")
                .path("spex.characters[0].playedBy[*].person.name").entityList(String.class).containsExactly("David Dahl");
        // Without spexId, a character's players in every production
        graphQl(MEMBER).document("query($s: ID!) { spex(id: $s) { characters { playedBy { person { name } } } } }").variable("s", spex).execute()
                .path("spex.characters[0].playedBy[*].person.name").entityList(String.class).containsExactly("Bertil Ågren", "David Dahl");

        graphQl(EDITOR).document("mutation($c: ID!) { taskCategoryUpdate(id: $c, input: {name: \"Teknik\", actorPresent: false, personOrder: FIRST_NAME, showTitle: false}) { personOrder showTitle } }")
                .variable("c", category).execute()
                .path("taskCategoryUpdate.personOrder").entity(String.class).isEqualTo("FIRST_NAME")
                .path("taskCategoryUpdate.showTitle").entity(Boolean.class).isEqualTo(false);
        // Left out, they stay as they are
        graphQl(EDITOR).document("mutation($c: ID!) { taskCategoryUpdate(id: $c, input: {name: \"Teknik\", actorPresent: false}) { personOrder showTitle } }")
                .variable("c", category).execute()
                .path("taskCategoryUpdate.personOrder").entity(String.class).isEqualTo("FIRST_NAME")
                .path("taskCategoryUpdate.showTitle").entity(Boolean.class).isEqualTo(false);
        // By first name, tasks by the first of their people: Anna (Ljud) before Cecilia (Ljus)
        graphQl(MEMBER).document(people).variable("s", spex).execute()
                .path("spex.people.tasks[*].task.name").entityList(String.class).containsExactly("Ljud", "Ljus")
                .path("spex.people.tasks[0].people[*].name").entityList(String.class).containsExactly("Anna Berg", "Bertil Ågren");
        // Visitors see nicknames, in their order
        graphQl(null).document("query($s: ID!) { spex(id: $s) { people { tasks { task { name } people { nickname } } } } }").variable("s", spex).execute()
                .path("spex.people.tasks[*].task.name").entityList(String.class).containsExactly("Ljud", "Ljus")
                .path("spex.people.tasks[0].people[*].nickname").entityList(String.class).containsExactly("Annan", "Bärtil");
        graphQl(null).document("query($c: ID!) { taskCategory(id: $c) { tasks { name position } } }").variable("c", category).execute()
                .path("taskCategory.tasks[*].name").entityList(String.class).containsExactly("Ljus", "Ljud");
        expectError(graphQl(EDITOR).document("mutation($c: ID!) { taskCreate(input: {name: \"Rök\", categoryId: $c, position: -1}) { id } }")
                .variable("c", category).execute(), "BAD_REQUEST");

        // The editors' order of the tasks: Ljud first; a list that leaves a task out is refused
        graphQl(EDITOR).document("mutation($c: ID!, $ids: [ID!]!) { tasksReorder(categoryId: $c, ids: $ids) { name position } }")
                .variable("c", category).variable("ids", List.of(sound, light)).execute()
                .path("tasksReorder[*].name").entityList(String.class).containsExactly("Ljud", "Ljus")
                .path("tasksReorder[*].position").entityList(Integer.class).containsExactly(1, 2);
        expectError(graphQl(EDITOR).document("mutation($c: ID!, $ids: [ID!]!) { tasksReorder(categoryId: $c, ids: $ids) { name } }")
                .variable("c", category).variable("ids", List.of(sound)).execute(), "BAD_REQUEST");
        expectError(graphQl(MEMBER).document("mutation($c: ID!, $ids: [ID!]!) { tasksReorder(categoryId: $c, ids: $ids) { name } }")
                .variable("c", category).variable("ids", List.of(light, sound)).execute(), "FORBIDDEN");

        // A task's name is shown unless its editors say otherwise; left out, it stays as it is
        graphQl(EDITOR).document("mutation($t: ID!, $c: ID!) { taskUpdate(id: $t, input: {name: \"Ljud\", categoryId: $c, showName: false}) { showName position } }")
                .variable("t", sound).variable("c", category).execute()
                .path("taskUpdate.showName").entity(Boolean.class).isEqualTo(false)
                .path("taskUpdate.position").entity(Integer.class).isEqualTo(1);
        graphQl(EDITOR).document("mutation($t: ID!, $c: ID!) { taskUpdate(id: $t, input: {name: \"Ljud\", categoryId: $c}) { showName } }")
                .variable("t", sound).variable("c", category).execute()
                .path("taskUpdate.showName").entity(Boolean.class).isEqualTo(false);
        graphQl(MEMBER).document("query($s: ID!) { spex(id: $s) { people { tasks { task { name showName } } } } }").variable("s", spex).execute()
                .path("spex.people.tasks[*].task.showName").entityList(Boolean.class).containsExactly(false, true);
    }

    @Test
    void aPageShowsTaskCategoriesInTheOrderTheirEditorsChose() {
        final String spex = createSpex("1984", "Lasse-Maja", null);
        final String tech = graphQl(EDITOR).document("mutation { taskCategoryCreate(input: {name: \"Teknik\", actorPresent: false}) { id } }")
                .execute().path("taskCategoryCreate.id").entity(String.class).get();
        final String stage = graphQl(EDITOR).document("mutation { taskCategoryCreate(input: {name: \"Scen\", actorPresent: false}) { id } }")
                .execute().path("taskCategoryCreate.id").entity(String.class).get();
        final String sound = task("Ljud", tech, 0);
        final String scenist = task("Scenist", stage, 0);
        final List<String> categories = new ArrayList<>(graphQl(EDITOR).document("{ taskCategories(includeRetired: true) { id } }")
                .execute().path("taskCategories[*].id").entityList(String.class).get());

        publish(spex);
        spexregisterAnswers("SpexipediaParticipants", """
                {"spexipediaParticipants": [
                  {"spexareId": "00000000-0000-7000-a000-000000000001", "nickname": "Bärtil", "name": "Bertil Ågren", "firstName": "Bertil", "lastName": "Ågren", "spexId": "%1$s", "taskIds": ["%2$s", "%3$s"], "characterIds": []}
                ]}""".formatted(spex, sound, scenist));

        // Teknik first once ordered so; by name, Scen came first
        categories.remove(tech);
        categories.addFirst(tech);
        graphQl(EDITOR).document("mutation($ids: [ID!]!) { taskCategoriesReorder(ids: $ids) { id position } }").variable("ids", categories).execute()
                .path("taskCategoriesReorder[0].id").entity(String.class).isEqualTo(tech)
                .path("taskCategoriesReorder[0].position").entity(Integer.class).isEqualTo(1);
        graphQl(MEMBER).document("query($s: ID!) { spex(id: $s) { people { tasks { task { name } } } } }").variable("s", spex).execute()
                .path("spex.people.tasks[*].task.name").entityList(String.class).containsExactly("Ljud", "Scenist");
        graphQl(null).document("{ taskCategories { id } }").execute()
                .path("taskCategories[0].id").entity(String.class).isEqualTo(tech);
        expectError(graphQl(EDITOR).document("mutation($ids: [ID!]!) { taskCategoriesReorder(ids: $ids) { id } }")
                .variable("ids", List.of(tech)).execute(), "BAD_REQUEST");
        expectError(graphQl(MEMBER).document("mutation($ids: [ID!]!) { taskCategoriesReorder(ids: $ids) { id } }")
                .variable("ids", categories).execute(), "FORBIDDEN");
    }

    private String task(final String name, final String categoryId, final int position) {
        return graphQl(EDITOR).document("mutation($n: String!, $c: ID!, $p: Int) { taskCreate(input: {name: $n, categoryId: $c, position: $p}) { id } }")
                .variable("n", name).variable("c", categoryId).variable("p", position).execute().path("taskCreate.id").entity(String.class).get();
    }
}
