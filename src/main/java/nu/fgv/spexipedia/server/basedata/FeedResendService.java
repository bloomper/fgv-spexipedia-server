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

import lombok.extern.slf4j.Slf4j;
import nu.fgv.spexipedia.server.feed.ChangeFeedService;
import nu.fgv.spexipedia.server.feed.ChangeType;
import nu.fgv.spexipedia.server.feed.FeedRecords;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Writes every base data record to the change feed again, as it is now. A feed entry keeps the record as it was when
 * it was written, so a field added to the feed reaches the consumers only for records that change afterwards; this
 * gives them all of it at once. Consumers apply the entries as ordinary changes.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
@Slf4j
@Service
public class FeedResendService {

    /**
     * How many characters or numbers are read at a time.
     */
    static final int CHUNK = 500;

    private final BaseDataService baseData;
    private final SpexCategoryRepository categoryRepository;
    private final SpexRepository spexRepository;
    private final TaskCategoryRepository taskCategoryRepository;
    private final TaskRepository taskRepository;
    private final ChangeFeedService feed;
    private final JdbcClient jdbc;

    public FeedResendService(final BaseDataService baseData, final SpexCategoryRepository categoryRepository,
                             final SpexRepository spexRepository, final TaskCategoryRepository taskCategoryRepository,
                             final TaskRepository taskRepository, final ChangeFeedService feed, final JdbcClient jdbc) {
        this.baseData = baseData;
        this.categoryRepository = categoryRepository;
        this.spexRepository = spexRepository;
        this.taskCategoryRepository = taskCategoryRepository;
        this.taskRepository = taskRepository;
        this.feed = feed;
        this.jdbc = jdbc;
    }

    /**
     * Writes every record once, in an order a consumer can apply as it reads: what a record refers to comes before it
     * (categories before spex, originals before revivals, task categories before tasks, spex before their characters
     * and numbers). A retired record is written as RETIRE, as retiring it was.
     *
     * @return how many entries were written
     */
    @Transactional
    public int resend() {
        int count = 0;

        for (final SpexCategory category : categoryRepository.findAllByOrderByFirstYearAscNameAsc()) {
            write(BaseDataKind.SPEX_CATEGORY, category.getUuid(), category.isRetired(), baseData.feedRecord(category));
            count++;
        }
        for (final TaskCategory category : taskCategoryRepository.findAllByOrderByPositionAscNameAsc()) {
            write(BaseDataKind.TASK_CATEGORY, category.getUuid(), category.isRetired(), baseData.feedRecord(category));
            count++;
        }
        for (final Task task : taskRepository.findAllWithCategories()) {
            write(BaseDataKind.TASK, task.getUuid(), task.isRetired(), baseData.feedRecord(task));
            count++;
        }
        for (final Spex spex : spexRepository.findAllWithParents().stream()
                .sorted(Comparator.comparing(Spex::isRevival).thenComparing(Spex::getYear).thenComparing(Spex::getId))
                .toList()) {
            write(BaseDataKind.SPEX, spex.getUuid(), spex.isRetired(), baseData.feedRecord(spex));
            count++;
        }
        count += inChunks("spex_character", FeedRecords::characters,
                character -> write(BaseDataKind.CHARACTER, character.id(), character.retired(), character));
        count += inChunks("spex_number", FeedRecords::numbers,
                number -> write(BaseDataKind.NUMBER, number.id(), number.retired(), number));
        log.info("Wrote {} base data records to the change feed again", count);
        return count;
    }

    private <T> int inChunks(final String table, final ChunkReader<T> reader, final Consumer<T> writer) {
        final List<Long> keys = jdbc.sql("SELECT id FROM " + table + " ORDER BY id").query(Long.class).list();

        for (int from = 0; from < keys.size(); from += CHUNK) {
            reader.read(jdbc, keys.subList(from, Math.min(from + CHUNK, keys.size()))).forEach(writer);
        }
        return keys.size();
    }

    private void write(final BaseDataKind kind, final UUID id, final boolean retired, final Object record) {
        feed.record(kind, id, retired ? ChangeType.RETIRE : ChangeType.UPSERT, null, record);
    }

    @FunctionalInterface
    private interface ChunkReader<T> {
        List<T> read(JdbcClient jdbc, List<Long> keys);
    }
}
