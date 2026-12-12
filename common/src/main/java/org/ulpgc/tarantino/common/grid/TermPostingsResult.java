package org.ulpgc.tarantino.common.grid;

import com.hazelcast.nio.ObjectDataInput;
import com.hazelcast.nio.ObjectDataOutput;
import com.hazelcast.nio.serialization.IdentifiedDataSerializable;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.io.IOException;

/**
 * What a {@link TermPostingsTask} returns (SPEC §4.2): the books and {@code tf}s of every segment it found, concatenated
 * in the order of its batches, and the worker and node that ran it.
 */
public final class TermPostingsResult implements IdentifiedDataSerializable {

    private String term;
    private int[] bookIds;
    private int[] tfs;
    private String worker;
    private String node;
    private long tookMicros;

    TermPostingsResult() {
    }

    TermPostingsResult(String term, int[] bookIds, int[] tfs, WorkerIdentity ranOn, long tookMicros) {
        this.term = term;
        this.bookIds = bookIds;
        this.tfs = tfs;
        this.worker = ranOn.workerId();
        this.node = ranOn.node();
        this.tookMicros = tookMicros;
    }

    public String term() {
        return term;
    }

    public int[] bookIds() {
        return bookIds;
    }

    public int[] tfs() {
        return tfs;
    }

    /** The worker and node of the member that ran the task. */
    public WorkerIdentity ranOn() {
        return new WorkerIdentity(worker, node);
    }

    public long tookMicros() {
        return tookMicros;
    }

    @Override
    public int getFactoryId() {
        return GridTaskFactory.FACTORY_ID;
    }

    @Override
    public int getClassId() {
        return GridTaskFactory.TERM_POSTINGS_RESULT;
    }

    @Override
    public void writeData(ObjectDataOutput out) throws IOException {
        out.writeString(term);
        out.writeIntArray(bookIds);
        out.writeIntArray(tfs);
        out.writeString(worker);
        out.writeString(node);
        out.writeLong(tookMicros);
    }

    @Override
    public void readData(ObjectDataInput in) throws IOException {
        term = in.readString();
        bookIds = in.readIntArray();
        tfs = in.readIntArray();
        worker = in.readString();
        node = in.readString();
        tookMicros = in.readLong();
    }
}
