package org.ulpgc.tarantino.common.grid;

import com.hazelcast.nio.ObjectDataInput;
import com.hazelcast.nio.ObjectDataOutput;
import com.hazelcast.nio.serialization.IdentifiedDataSerializable;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.io.IOException;

/** What an {@link IndexMemoryTask} returns: the owned and backup entry memory of both index maps on one member, in bytes. */
public final class IndexMemoryResult implements IdentifiedDataSerializable {

    private String worker;
    private String node;
    private long ownedBytes;
    private long backupBytes;

    IndexMemoryResult() {
    }

    IndexMemoryResult(WorkerIdentity ranOn, long ownedBytes, long backupBytes) {
        this.worker = ranOn.workerId();
        this.node = ranOn.node();
        this.ownedBytes = ownedBytes;
        this.backupBytes = backupBytes;
    }

    /** The worker and node of the member that ran the task. */
    public WorkerIdentity ranOn() {
        return new WorkerIdentity(worker, node);
    }

    public long ownedBytes() {
        return ownedBytes;
    }

    public long backupBytes() {
        return backupBytes;
    }

    @Override
    public int getFactoryId() {
        return GridTaskFactory.FACTORY_ID;
    }

    @Override
    public int getClassId() {
        return GridTaskFactory.INDEX_MEMORY_RESULT;
    }

    @Override
    public void writeData(ObjectDataOutput out) throws IOException {
        out.writeString(worker);
        out.writeString(node);
        out.writeLong(ownedBytes);
        out.writeLong(backupBytes);
    }

    @Override
    public void readData(ObjectDataInput in) throws IOException {
        worker = in.readString();
        node = in.readString();
        ownedBytes = in.readLong();
        backupBytes = in.readLong();
    }
}
