package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.cluster.Member;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import com.hazelcast.partition.Partition;
import org.ulpgc.tarantino.common.grid.GridBookMetadata;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.MemberIdentity;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;
import org.ulpgc.tarantino.query.model.QueryPlacement.GridPublishedCounts;
import org.ulpgc.tarantino.query.model.QueryPlacement.TermPlacement;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.ports.GridPlacementReader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Computes the logical {@code published_*} counts and {@code ?term=} partition ownership for
 * {@code GET /internal/placement} strictly through Hazelcast 5.7.0's public API (SPEC §6.8): {@code localKeySet()}
 * plus chunked {@code getAll()} on existing maps only, and {@code PartitionService.getPartition(term)}. Never creates
 * maps for generations that do not exist yet.
 */
public class HazelcastGridPlacementReader implements GridPlacementReader {

    static final int DEFAULT_CHUNK_SIZE = 1000;

    private final Supplier<HazelcastInstance> hazelcast;
    private final int chunkSize;

    public HazelcastGridPlacementReader(Supplier<HazelcastInstance> hazelcast) {
        this(hazelcast, DEFAULT_CHUNK_SIZE);
    }

    HazelcastGridPlacementReader(Supplier<HazelcastInstance> hazelcast, int chunkSize) {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("chunkSize must be positive: " + chunkSize);
        }
        this.hazelcast = hazelcast;
        this.chunkSize = chunkSize;
    }

    @Override
    public GridPublishedCounts publishedCounts(Snapshot snapshot) {
        if (snapshot == null) {
            return null;
        }
        if (snapshot.batchIds().isEmpty() && snapshot.bookIds().isEmpty()) {
            return GridPublishedCounts.ZERO;
        }
        HazelcastInstance member = runningMember();
        if (member == null) {
            return null;
        }
        long entriesOwned = 0L;
        long postingsOwned = 0L;
        if (!snapshot.batchIds().isEmpty()) {
            Optional<IMap<PostingKey, PostingSegment>> postingsMap = existingMap(
                    member, GridContracts.postings(snapshot.generation()));
            if (postingsMap.isPresent()) {
                long[] counts = countPublishedPostings(postingsMap.get(), snapshot.batchIds());
                entriesOwned = counts[0];
                postingsOwned = counts[1];
            }
        }
        long metadataOwned = 0L;
        if (!snapshot.bookIds().isEmpty()) {
            Optional<IMap<Integer, GridBookMetadata>> metadataMap = existingMap(
                    member, GridContracts.metadata(snapshot.generation()));
            if (metadataMap.isPresent()) {
                metadataOwned = countPublishedMetadata(metadataMap.get(), snapshot.bookIds());
            }
        }
        return new GridPublishedCounts(entriesOwned, postingsOwned, metadataOwned);
    }

    @Override
    public Optional<TermPlacement> termPlacement(String term) {
        if (term == null || term.isBlank()) {
            return Optional.empty();
        }
        HazelcastInstance member = runningMember();
        if (member == null) {
            return Optional.empty();
        }
        Partition partition = member.getPartitionService().getPartition(term);
        Member owner = partition.getOwner();
        String ownerWorkerId = owner == null ? null : MemberIdentity.of(owner).workerId();
        return Optional.of(new TermPlacement(term, partition.getPartitionId(), ownerWorkerId));
    }

    private long[] countPublishedPostings(IMap<PostingKey, PostingSegment> postingsMap, Set<String> publishedBatches) {
        List<PostingKey> ownedPublishedKeys = new ArrayList<>();
        for (PostingKey key : postingsMap.localKeySet()) {
            if (publishedBatches.contains(key.batchId())) {
                ownedPublishedKeys.add(key);
            }
        }
        long entriesOwned = 0L;
        long postingsOwned = 0L;
        for (int start = 0; start < ownedPublishedKeys.size(); start += chunkSize) {
            int end = Math.min(start + chunkSize, ownedPublishedKeys.size());
            Set<PostingKey> chunk = new HashSet<>(ownedPublishedKeys.subList(start, end));
            Map<PostingKey, PostingSegment> segments = postingsMap.getAll(chunk);
            for (PostingSegment segment : segments.values()) {
                if (segment != null) {
                    entriesOwned++;
                    postingsOwned += segment.bookIds().length;
                }
            }
        }
        return new long[] {entriesOwned, postingsOwned};
    }

    private static long countPublishedMetadata(IMap<Integer, GridBookMetadata> metadataMap, Set<Integer> publishedBooks) {
        long metadataOwned = 0L;
        for (Integer bookId : metadataMap.localKeySet()) {
            if (publishedBooks.contains(bookId)) {
                metadataOwned++;
            }
        }
        return metadataOwned;
    }

    private HazelcastInstance runningMember() {
        try {
            HazelcastInstance member = hazelcast.get();
            if (member == null || !member.getLifecycleService().isRunning()) {
                return null;
            }
            return member;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Optional<IMap<K, V>> existingMap(HazelcastInstance member, String mapName) {
        return member.getDistributedObjects().stream()
                .filter(object -> object instanceof IMap<?, ?> && mapName.equals(object.getName()))
                .map(object -> (IMap<K, V>) object)
                .findFirst();
    }
}
