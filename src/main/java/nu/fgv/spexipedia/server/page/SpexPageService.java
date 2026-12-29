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

import nu.fgv.spexipedia.server.audit.AuditService;
import nu.fgv.spexipedia.server.util.StoredText;
import nu.fgv.spexipedia.server.basedata.BaseDataService;
import nu.fgv.spexipedia.server.basedata.Spex;
import nu.fgv.spexipedia.server.content.ContentService;
import nu.fgv.spexipedia.server.content.ListStore;
import nu.fgv.spexipedia.server.content.ListStore.CreditRef;
import nu.fgv.spexipedia.server.content.ListStore.PlacedImage;
import nu.fgv.spexipedia.server.image.ImageService;
import nu.fgv.spexipedia.server.kind.FactValueType;
import nu.fgv.spexipedia.server.kind.Kind;
import nu.fgv.spexipedia.server.kind.KindService;
import nu.fgv.spexipedia.server.kind.KindType;
import nu.fgv.spexipedia.server.kind.SectionContent;
import nu.fgv.spexipedia.server.revision.Revision;
import nu.fgv.spexipedia.server.revision.RevisionDto;
import nu.fgv.spexipedia.server.revision.RevisionService;
import nu.fgv.spexipedia.server.revision.RevisionTarget;
import nu.fgv.spexipedia.server.search.IndexEvent;
import nu.fgv.spexipedia.server.search.SearchKind;
import nu.fgv.spexipedia.server.user.Caller;
import nu.fgv.spexipedia.server.user.CallerService;
import nu.fgv.spexipedia.server.util.Texts;
import nu.fgv.spexipedia.server.util.error.BadRequestException;
import nu.fgv.spexipedia.server.util.error.ConflictException;
import nu.fgv.spexipedia.server.util.error.ResourceNotFoundException;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Spex pages (section 4.2 of the spec). Visitors see published pages; AUTHOR sees all and changes texts and images;
 * EDITOR publishes. Texts are revised like articles: every changed text is a revision, and saving over someone else's
 * newer revision is refused.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
@Service
public class SpexPageService {

    public static final String INTRODUCTION = "INTRODUCTION";
    public static final String DESCRIPTION = "DESCRIPTION";
    public static final String SYNOPSIS = "SYNOPSIS";

    private final SpexPageRepository repository;
    private final BaseDataService baseData;
    private final ListStore lists;
    private final ImageService imageService;
    private final KindService kindService;
    private final RevisionService revisionService;
    private final CallerService callerService;
    private final AuditService auditService;
    private final ApplicationEventPublisher events;

    @SuppressWarnings("java:S107")
    public SpexPageService(final SpexPageRepository repository, final BaseDataService baseData, final ListStore lists,
                           final ImageService imageService, final KindService kindService, final RevisionService revisionService,
                           final CallerService callerService, final AuditService auditService,
                           final ApplicationEventPublisher events) {
        this.repository = repository;
        this.baseData = baseData;
        this.lists = lists;
        this.imageService = imageService;
        this.kindService = kindService;
        this.revisionService = revisionService;
        this.callerService = callerService;
        this.auditService = auditService;
        this.events = events;
    }

    private boolean author() {
        return callerService.currentIfAny().map(Caller::isAuthor).orElse(false);
    }

    /**
     * Whether the viewer sees unpublished pages.
     */
    public boolean isAuthor() {
        return author();
    }

    private static SpexPageDto toDto(final SpexPage page) {
        final CreditRef wornBy = page.getVestWornBySpexare() == null && page.getVestWornByName() == null ? null
                : new CreditRef(page.getVestWornBySpexare(), page.getVestWornByName());

        return new SpexPageDto(page.getSpex().getId(), page.getSpex().getUuid(),
                page.getPremiere() == null ? null : page.getPremiere().toString(), page.getPerformances(), page.getIntroduction(),
                page.getShortDescription(),
                page.getDescription(),
                page.getSynopsis(), page.getRebus() == null ? null : page.getRebus().getId(),
                page.getRebusSolution() == null ? null : page.getRebusSolution().getId(), page.getRebusSolutionText(), page.getVestDescription(), wornBy,
                page.isPublished(), page.getLastModifiedAt());
    }

    /**
     * The page as the viewer may see it: null for visitors and members while it is unpublished.
     */
    @Transactional(readOnly = true)
    public Optional<SpexPageDto> page(final long spexKey) {
        final Spex spex = baseData.requireSpexByKey(spexKey);
        final SpexPageDto page = repository.findBySpex(spex).map(SpexPageService::toDto)
                .orElseGet(() -> SpexPageDto.empty(spex.getId(), spex.getUuid()));

        return page.published() || author() ? Optional.of(page) : Optional.empty();
    }

    /**
     * Pages of many spex, as the viewer may see them, by spex key.
     */
    @Transactional(readOnly = true)
    public Map<Long, SpexPageDto> pages(final Collection<Long> spexKeys) {
        final boolean author = author();

        return repository.findBySpexKeys(spexKeys).stream()
                .filter(page -> author || page.isPublished())
                .collect(Collectors.toMap(page -> page.getSpex().getId(), SpexPageService::toDto));
    }

    /**
     * A revival's parent's page, whether published or not: a published revival's page shows its parent's content.
     */
    @Transactional(readOnly = true)
    public Optional<SpexPageDto> parentPage(final long parentKey) {
        return repository.findBySpexKeys(List.of(parentKey)).stream().findFirst().map(SpexPageService::toDto);
    }

    @Transactional(readOnly = true)
    public Set<Long> publishedSpexKeys() {
        return new HashSet<>(repository.findPublishedSpexKeys());
    }

    @Transactional(readOnly = true)
    public Set<UUID> publishedSpexIds() {
        return new HashSet<>(repository.findPublishedSpexIds());
    }

    @Transactional(readOnly = true)
    public List<SpexPageDto> publishedWithPremiere() {
        return repository.findPublishedWithPremiere().stream().map(SpexPageService::toDto).toList();
    }

    private SpexPage pageOf(final Spex spex) {
        return repository.findBySpex(spex).orElseGet(() -> {
            final SpexPage page = new SpexPage();

            page.setSpex(spex);
            return repository.save(page);
        });
    }

    /**
     * AUTHOR. The page's texts; each changed text is a revision. Refused when a base revision given is no longer the
     * text's latest: someone else saved in between, and the editor is shown the difference to merge.
     */
    @Transactional
    public SpexPageDto update(final UUID spexId, final PageInput input) {
        callerService.current().requireAuthor();

        final Spex spex = baseData.requireSpex(spexId);
        final SpexPage page = pageOf(spex);
        final Map<String, String> texts = new LinkedHashMap<>();

        texts.put(INTRODUCTION, Texts.optional(input.introduction(), 20_000, "introduction"));
        texts.put(DESCRIPTION, Texts.optional(input.description(), 200_000, "description"));
        texts.put(SYNOPSIS, Texts.optional(input.synopsis(), 200_000, "synopsis"));

        final Map<String, String> current = Map.of(
                INTRODUCTION, Objects.requireNonNullElse(page.getIntroduction(), ""),
                DESCRIPTION, Objects.requireNonNullElse(page.getDescription(), ""),
                SYNOPSIS, Objects.requireNonNullElse(page.getSynopsis(), ""));

        for (final Map.Entry<String, String> text : texts.entrySet()) {
            final String field = text.getKey();
            final String value = Objects.requireNonNullElse(text.getValue(), "");

            if (value.equals(current.get(field))) {
                continue;
            }

            final UUID base = input.baseRevisionIds() == null ? null : input.baseRevisionIds().get(field);
            final UUID latest = revisionService.latest(RevisionTarget.SPEX_PAGE, spex.getUuid(), field).map(Revision::getUuid).orElse(null);

            if (input.baseRevisionIds() != null && !Objects.equals(base, latest)) {
                throw new ConflictException("error.revision.conflict", field);
            }
            revisionService.record(RevisionTarget.SPEX_PAGE, spex.getUuid(), field, spex.label(), value, null);
        }
        page.setPremiere(date(input.premiere()));
        page.setIntroduction(texts.get(INTRODUCTION));
        page.setShortDescription(Texts.optional(input.shortDescription(), 1000, "shortDescription"));
        page.setDescription(texts.get(DESCRIPTION));
        page.setSynopsis(texts.get(SYNOPSIS));
        page.setVestDescription(Texts.optional(input.vestDescription(), 20_000, "vestDescription"));

        final CreditRef wornBy = input.vestWornBy() == null || (input.vestWornBy().spexareId() == null
                && Texts.clean(input.vestWornBy().name()) == null) ? null : ContentService.credit(input.vestWornBy());

        page.setVestWornBySpexare(wornBy == null ? null : wornBy.spexareId());
        page.setVestWornByName(wornBy == null ? null : wornBy.name());
        events.publishEvent(new IndexEvent(SearchKind.SPEX, spex.getUuid()));
        auditService.record("UPDATE", "SPEX_PAGE", spex.getUuid(), StoredText.of("audit.spexPage.update", spex.label()));
        return toDto(page);
    }

    private static @Nullable LocalDate date(final @Nullable String text) {
        final String cleaned = Texts.clean(text);

        try {
            return cleaned == null ? null : LocalDate.parse(cleaned);
        } catch (final DateTimeParseException e) {
            throw new BadRequestException("error.date.invalid", cleaned);
        }
    }

    /**
     * AUTHOR. The images of a section's group, in order, with captions: an image section's per image kind of that
     * section (the first kind when none is given), the vest's without kinds.
     *
     * @param sectionId a section kind of content IMAGES or VEST
     */
    @Transactional
    public SpexPageDto setImages(final UUID spexId, final UUID sectionId, final @Nullable UUID kindId,
                                 final List<ContentService.ImageRef> images) {
        callerService.current().requireAuthor();

        final Spex spex = baseData.requireSpex(spexId);
        final Kind section = imageSection(sectionId);
        Kind kind = null;

        if (section.getContent() == SectionContent.IMAGES) {
            kind = kindId == null
                    ? kindService.firstImageKind(section).orElseThrow(() -> new BadRequestException("error.field.invalid", "kindId"))
                    : kindService.requireImageKind(kindId, section, null);
        } else if (kindId != null) {
            throw new BadRequestException("error.field.invalid", "kindId");
        }

        final Long kindKey = kind == null ? null : kind.getId();

        lists.setPageImages(spex.getId(), section.getId(), kindKey, images.stream()
                .map(image -> new PlacedImage(imageService.requireUsable(image.imageId()).getId(), kindKey,
                        Texts.optional(image.caption(), 1000, "caption")))
                .toList());
        auditService.record("UPDATE", "SPEX_PAGE", spex.getUuid(), StoredText.of("audit.spexPage.images",
                StoredText.of("audit.name", (kind == null ? section : kind).getNameSv(), (kind == null ? section : kind).getNameEn()),
                spex.label()));
        return toDto(pageOf(spex));
    }

    /**
     * A section kind whose sections show images uploaded to Spexipedia: an image section or the vest.
     */
    public Kind imageSection(final UUID sectionId) {
        final Kind section = kindService.kind(sectionId).orElseThrow(() -> new ResourceNotFoundException(Kind.class, sectionId));

        if (section.getType() != KindType.SECTION
                || (section.getContent() != SectionContent.IMAGES && section.getContent() != SectionContent.VEST)) {
            throw new BadRequestException("error.kind.wrongType", section.getNameSv());
        }
        return section;
    }

    /**
     * AUTHOR. The facts of a spex (spec 4.2), replacing its earlier ones; at most one per fact kind.
     */
    @Transactional
    public SpexPageDto setFacts(final UUID spexId, final List<FactInput> facts) {
        callerService.current().requireAuthor();

        final Spex spex = baseData.requireSpex(spexId);
        final Map<Long, ListStore.Fact> byKind = new LinkedHashMap<>();

        for (final FactInput fact : facts) {
            final Kind kind = kindService.require(fact.kindId(), KindType.FACT, null, null);
            final String value = kind.getValueType() == FactValueType.DATE
                    ? Texts.partialDate(fact.value()) : Texts.optional(fact.value(), 1000, "value");

            if (value != null) {
                byKind.put(kind.getId(), new ListStore.Fact(kind.getId(), value));
            }
        }
        lists.setFacts(spex.getId(), List.copyOf(byKind.values()));
        auditService.record("UPDATE", "SPEX_PAGE", spex.getUuid(), StoredText.of("audit.spexPage.facts", spex.label()));
        return toDto(pageOf(spex));
    }

    public List<ListStore.Fact> facts(final long spexKey) {
        return lists.facts(spexKey);
    }

    /**
     * AUTHOR. Where and how often the production played (spec 4.2): its number of performances, kept by hand (home and
     * on tour together), its home venues in order and its tours, replacing the earlier ones. A revival's are its own.
     */
    @Transactional
    public SpexPageDto setPerformances(final UUID spexId, final PerformancesInput input) {
        callerService.current().requireAuthor();

        final Spex spex = baseData.requireSpex(spexId);
        final SpexPage page = pageOf(spex);
        final List<ListStore.Tour> tours = new ArrayList<>();

        if (input.tours().size() > MAX_TOURS) {
            throw new BadRequestException("error.field.invalid", "tours");
        }
        for (final TourInput tour : input.tours()) {
            final String place = Texts.optional(tour.place(), 200, "place");
            final String from = Texts.partialDate(tour.from());
            final String to = Texts.partialDate(tour.to());

            if (place == null) {
                throw new BadRequestException("error.field.invalid", "place");
            }
            if (from != null && to != null && endsBefore(to, from)) {
                throw new BadRequestException("error.field.invalid", "to");
            }
            tours.add(new ListStore.Tour(place, from, to, count(tour.performances()), Texts.optional(tour.note(), 1000, "note")));
        }
        page.setPerformances(count(input.performances()));
        lists.setVenues(spex.getId(), venues(input.venues()));
        lists.setTours(spex.getId(), tours);
        auditService.record("UPDATE", "SPEX_PAGE", spex.getUuid(), StoredText.of("audit.spexPage.performances", spex.label()));
        return toDto(page);
    }

    /**
     * REVIVAL (Nyuppsättning, when a revival is closed) or EDITOR. A revival's premiere, home venues and number of
     * performances as Nyuppsättning recorded them; its tours are left as they are.
     */
    @Transactional
    public SpexPageDto setRevivalPerformances(final UUID spexId, final @Nullable String premiere, final List<String> venues,
                                              final @Nullable Integer performances) {
        final Caller caller = callerService.current();

        if (!caller.isEditor() && !caller.isRevivalService()) {
            throw new AccessDeniedException("EDITOR or REVIVAL required");
        }

        final Spex spex = baseData.requireSpex(spexId);

        if (!spex.isRevival()) {
            throw new BadRequestException("error.spex.notRevival");
        }

        final SpexPage page = pageOf(spex);

        page.setPremiere(date(premiere));
        page.setPerformances(count(performances));
        lists.setVenues(spex.getId(), venues(venues));
        events.publishEvent(new IndexEvent(SearchKind.SPEX, spex.getUuid()));
        auditService.record("UPDATE", "SPEX_PAGE", spex.getUuid(), StoredText.of("audit.spexPage.performances", spex.label()));
        return toDto(page);
    }

    public List<String> venues(final long spexKey) {
        return lists.venues(spexKey);
    }

    public List<ListStore.Tour> tours(final long spexKey) {
        return lists.tours(spexKey);
    }

    private static final int MAX_VENUES = 50;
    private static final int MAX_TOURS = 100;
    private static final int MAX_PERFORMANCES = 100_000;

    private static @Nullable Integer count(final @Nullable Integer performances) {
        if (performances != null && (performances < 0 || performances > MAX_PERFORMANCES)) {
            throw new BadRequestException("error.field.invalid", "performances");
        }
        return performances;
    }

    /**
     * The venues cleaned, without blanks and repeats, in order.
     */
    private static List<String> venues(final List<String> venues) {
        final Set<String> cleaned = new LinkedHashSet<>();

        for (final String venue : venues) {
            final String name = Texts.optional(venue, 200, "venues");

            if (name != null) {
                cleaned.add(name);
            }
        }
        if (cleaned.size() > MAX_VENUES) {
            throw new BadRequestException("error.field.invalid", "venues");
        }
        return List.copyOf(cleaned);
    }

    /**
     * Whether a partial date ends before another, compared as precisely as both are given: 2024 does not end before
     * 2024-05.
     */
    static boolean endsBefore(final String to, final String from) {
        final int length = Math.min(to.length(), from.length());

        return to.substring(0, length).compareTo(from.substring(0, length)) < 0;
    }

    public List<PlacedImage> images(final long spexKey, final long sectionKey) {
        return lists.pageImages(spexKey, sectionKey);
    }

    /**
     * AUTHOR. Photos from Spexgram for a section: GROUP, BOARD, or ACTOR with a character.
     */
    @Transactional
    public SpexPageDto setPhotos(final UUID spexId, final String section, final @Nullable Long characterKey, final List<UUID> itemIds) {
        callerService.current().requireAuthor();

        final Spex spex = baseData.requireSpex(spexId);

        if ("ACTOR".equals(section) == (characterKey == null)) {
            throw new BadRequestException("error.photos.character");
        }
        if (itemIds.size() > 200) {
            throw new BadRequestException("error.tooMany", 200);
        }
        lists.setPhotos(spex.getId(), section, characterKey == null ? 0 : characterKey, itemIds.stream().distinct().toList());
        auditService.record("UPDATE", "SPEX_PAGE", spex.getUuid(),
                StoredText.of("audit.spexPage.photos", StoredText.of("audit.spexPage.section." + section), spex.label()));
        return toDto(pageOf(spex));
    }

    public List<UUID> photos(final long spexKey, final String section, final long characterKey) {
        return lists.photos(spexKey, section, characterKey);
    }

    /**
     * AUTHOR. The rebus and its solution: an image, a text, or both.
     */
    @Transactional
    public SpexPageDto setRebus(final UUID spexId, final @Nullable UUID rebusImageId, final @Nullable UUID solutionImageId,
                                final @Nullable String solutionText) {
        callerService.current().requireAuthor();

        final Spex spex = baseData.requireSpex(spexId);
        final SpexPage page = pageOf(spex);

        page.setRebus(rebusImageId == null ? null : imageService.requireUsable(rebusImageId));
        page.setRebusSolution(solutionImageId == null ? null : imageService.requireUsable(solutionImageId));
        page.setRebusSolutionText(Texts.optional(solutionText, 5000, "solutionText"));
        auditService.record("UPDATE", "SPEX_PAGE", spex.getUuid(), StoredText.of("audit.spexPage.rebus", spex.label()));
        return toDto(page);
    }

    /**
     * EDITOR. New pages start unpublished.
     */
    @Transactional
    public SpexPageDto setPublished(final UUID spexId, final boolean published) {
        callerService.current().requireEditor();

        final Spex spex = baseData.requireSpex(spexId);
        final SpexPage page = pageOf(spex);

        setPublished(spex, page, published);
        return toDto(page);
    }

    private void setPublished(final Spex spex, final SpexPage page, final boolean published) {
        page.setPublished(published);
        events.publishEvent(new IndexEvent(SearchKind.SPEX, spex.getUuid()));
        auditService.record(published ? "PUBLISH" : "UNPUBLISH", "SPEX_PAGE", spex.getUuid(),
                StoredText.of(published ? "audit.spexPage.publish" : "audit.spexPage.unpublish", spex.label()));
    }

    /**
     * The most spex pages one call publishes by id.
     */
    public static final int MAX_BULK = 1000;

    /**
     * EDITOR. Publishes the pages of the spex given, or without ids every unpublished page of a spex that is not
     * retired, each as {@link #setPublished(UUID, boolean)} does (search index, audit log). Pages already published are
     * left as they are. Returns how many were published.
     */
    @Transactional
    public int publishAll(final @Nullable List<UUID> spexIds) {
        callerService.current().requireEditor();
        if (spexIds != null && spexIds.size() > MAX_BULK) {
            throw new BadRequestException("error.tooMany", MAX_BULK);
        }

        final List<Spex> spex = spexIds == null ? baseData.spexEntities(false)
                : spexIds.stream().distinct().map(baseData::requireSpex).toList();
        int published = 0;

        for (final Spex one : spex) {
            final SpexPage page = pageOf(one);

            if (!page.isPublished()) {
                setPublished(one, page, true);
                published++;
            }
        }
        return published;
    }

    /**
     * The ids of the latest revisions of the texts, to pass back when saving; none for visitors.
     */
    @Transactional(readOnly = true)
    public RevisionIdsDto revisionIds(final UUID spexId) {
        if (!callerService.currentIfAny().map(Caller::isUser).orElse(false)) {
            return new RevisionIdsDto(null, null, null);
        }
        return new RevisionIdsDto(latestRevision(spexId, INTRODUCTION), latestRevision(spexId, DESCRIPTION),
                latestRevision(spexId, SYNOPSIS));
    }

    private @Nullable UUID latestRevision(final UUID spexId, final String field) {
        return revisionService.latest(RevisionTarget.SPEX_PAGE, spexId, field).map(Revision::getUuid).orElse(null);
    }

    @Transactional(readOnly = true)
    public List<RevisionDto> history(final UUID spexId) {
        return revisionService.history(RevisionTarget.SPEX_PAGE, spexId);
    }

    public record RevisionIdsDto(@Nullable UUID introduction, @Nullable UUID description, @Nullable UUID synopsis) {
    }

    public record PageInput(@Nullable String premiere, @Nullable String introduction,
                            @Nullable String shortDescription, @Nullable String description, @Nullable String synopsis,
                            @Nullable String vestDescription,
                            @Nullable CreditRef vestWornBy, @Nullable Map<String, UUID> baseRevisionIds) {
    }

    public record FactInput(UUID kindId, @Nullable String value) {
    }

    public record PerformancesInput(@Nullable Integer performances, List<String> venues, List<TourInput> tours) {
    }

    public record TourInput(@Nullable String place, @Nullable String from, @Nullable String to,
                            @Nullable Integer performances, @Nullable String note) {
    }
}
