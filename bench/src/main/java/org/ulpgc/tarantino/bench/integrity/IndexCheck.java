package org.ulpgc.tarantino.bench.integrity;

import org.ulpgc.tarantino.bench.integrity.IndexReport.BookNotServed;
import org.ulpgc.tarantino.bench.integrity.IndexReport.InstanceTotals;
import org.ulpgc.tarantino.common.config.IndexDesign;

import java.util.List;
import java.util.Optional;

/** The index part of {@code bench integrity} (SPEC §8.5), from what every alive worker reported. */
final class IndexCheck {

    private final IndexDesign design;
    private final String indexVersion;
    private final PublishedTotals published;

    IndexCheck(IndexDesign design, String indexVersion, PublishedTotals published) {
        this.design = design;
        this.indexVersion = indexVersion;
        this.published = published;
    }

    IndexReport check(List<InstanceIndex> alive, List<BookNotServed> booksNotServed) {
        List<InstanceIndex> ready = alive.stream().filter(InstanceIndex::ready).toList();
        boolean gridMembersAgree = design == IndexDesign.GRID && alive.stream().allMatch(this::onTheVersion);
        return new IndexReport(design.variableValue(), indexVersion, published,
                alive.stream().filter(instance -> !instance.ready()).map(InstanceIndex::workerId).toList(),
                ready.stream().filter(instance -> !onTheVersion(instance)).map(InstanceIndex::workerId).toList(),
                design == IndexDesign.LOCAL ? localCountsThatDiffer(ready) : List.of(),
                gridMembersAgree, gridMembersAgree ? PublishedTotals.sum(alive.stream().flatMap(instance -> instance.totals().stream()).toList()) : null,
                booksNotServed);
    }

    private List<InstanceTotals> localCountsThatDiffer(List<InstanceIndex> ready) {
        return ready.stream()
                .filter(instance -> !instance.totals().equals(Optional.of(published)))
                .map(instance -> new InstanceTotals(instance.workerId(), instance.totals().orElse(null)))
                .toList();
    }

    private boolean onTheVersion(InstanceIndex instance) {
        return instance.indexVersion().equals(Optional.of(indexVersion));
    }
}
