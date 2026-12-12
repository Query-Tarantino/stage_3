package org.ulpgc.tarantino.common.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.core.HazelcastInstanceAware;
import com.hazelcast.nio.ObjectDataInput;
import com.hazelcast.nio.ObjectDataOutput;
import com.hazelcast.nio.serialization.IdentifiedDataSerializable;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.TaskLog;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reads the postings of one term in some batches on the member that owns the term (SPEC §4.2 and §11.3), submitted with
 * {@code submitToKeyOwner(task, term)}: one {@code getAll} on {@code postings-g<generation>}, all in that member's
 * partition, with the segments concatenated in the order of {@code batchIds}. With {@code trace} it writes its
 * {@code task} line (SPEC §4.8).
 */
public final class TermPostingsTask implements Callable<TermPostingsResult>, IdentifiedDataSerializable, HazelcastInstanceAware {

    private int generation;
    private String term;
    private List<String> batchIds;
    private String requestId;
    private boolean trace;
    private transient HazelcastInstance member;

    TermPostingsTask() {
    }

    public TermPostingsTask(int generation, String term, List<String> batchIds, String requestId, boolean trace) {
        this.generation = generation;
        this.term = term;
        this.batchIds = List.copyOf(batchIds);
        this.requestId = requestId;
        this.trace = trace;
    }

    @Override
    public TermPostingsResult call() {
        long started = System.nanoTime();
        Set<PostingKey> keys = batchIds.stream().map(batchId -> new PostingKey(term, batchId)).collect(Collectors.toSet());
        Map<PostingKey, PostingSegment> found = member.<PostingKey, PostingSegment>getMap(GridContracts.postings(generation)).getAll(keys);
        List<PostingSegment> segments = batchIds.stream().map(batchId -> found.get(new PostingKey(term, batchId)))
                .filter(Objects::nonNull)
                .toList();
        int[] bookIds = concatenated(segments, PostingSegment::bookIds);
        int[] tfs = concatenated(segments, PostingSegment::tfs);
        long tookMicros = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - started);
        WorkerIdentity identity = MemberIdentity.of(member.getCluster().getLocalMember());
        if (trace) {
            new TaskLog(identity).write(TaskLog.TERM_POSTINGS, requestId, term, bookIds.length, tookMicros);
        }
        return new TermPostingsResult(term, bookIds, tfs, identity, tookMicros);
    }

    @Override
    public void setHazelcastInstance(HazelcastInstance member) {
        this.member = member;
    }

    @Override
    public int getFactoryId() {
        return GridTaskFactory.FACTORY_ID;
    }

    @Override
    public int getClassId() {
        return GridTaskFactory.TERM_POSTINGS_TASK;
    }

    @Override
    public void writeData(ObjectDataOutput out) throws IOException {
        out.writeInt(generation);
        out.writeString(term);
        out.writeStringArray(batchIds.toArray(String[]::new));
        out.writeString(requestId);
        out.writeBoolean(trace);
    }

    @Override
    public void readData(ObjectDataInput in) throws IOException {
        generation = in.readInt();
        term = in.readString();
        batchIds = List.of(in.readStringArray());
        requestId = in.readString();
        trace = in.readBoolean();
    }

    private static int[] concatenated(List<PostingSegment> segments, Function<PostingSegment, int[]> array) {
        return segments.stream().flatMapToInt(segment -> Arrays.stream(array.apply(segment))).toArray();
    }
}
