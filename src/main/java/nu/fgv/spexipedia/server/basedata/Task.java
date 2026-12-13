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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import nu.fgv.spexipedia.server.util.AbstractAuditable;

import java.util.UUID;

/**
 * A job in a spex, e.g. Regissör or Fondmålare.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
@Entity
@Table(name = "task")
@Getter
@Setter
public class Task extends AbstractAuditable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "uuid", nullable = false, updatable = false)
    private UUID uuid;

    @Column(name = "name", nullable = false)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private TaskCategory category;

    /**
     * Whether it is a task of the direktion, shown as such on spex pages.
     */
    @Column(name = "board", nullable = false)
    private boolean board;

    /**
     * Where it comes in its category on spex pages; tasks with the same position come by name.
     */
    @Column(name = "position", nullable = false)
    private int position;

    /**
     * Whether a spex page shows its name beside its people; without, they stand alone (Ensemblist under Ensemble).
     */
    @Column(name = "show_name", nullable = false)
    private boolean showName = true;

    @Column(name = "retired", nullable = false)
    private boolean retired;
}
