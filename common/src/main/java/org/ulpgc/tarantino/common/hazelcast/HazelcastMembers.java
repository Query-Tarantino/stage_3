package org.ulpgc.tarantino.common.hazelcast;

import com.hazelcast.config.Config;
import com.hazelcast.config.ExecutorConfig;
import com.hazelcast.config.JoinConfig;
import com.hazelcast.config.ListenerConfig;
import com.hazelcast.config.MapConfig;
import com.hazelcast.config.MapPartitionLostListenerConfig;
import com.hazelcast.config.PartitionGroupConfig;
import com.hazelcast.config.QueueConfig;
import com.hazelcast.spi.properties.ClusterProperty;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.GridEventLog;
import org.ulpgc.tarantino.common.grid.GridSerialization;
import org.ulpgc.tarantino.common.grid.MemberIdentity;
import org.ulpgc.tarantino.common.operations.GridLog;
import org.ulpgc.tarantino.common.messaging.MessagingContracts;

import java.util.ArrayList;
import java.util.List;

/**
 * The Hazelcast member embedded in every worker (SPEC §4.2): it joins the members of {@code TARANTINO_HAZELCAST} over
 * TCP/IP without multicast, announces {@code TARANTINO_ADVERTISE_HOST} and {@code TARANTINO_HAZELCAST_PORT}, keeps one
 * synchronous backup of each queue on another node, and is removed from the cluster by the deadline failure detector
 * after {@code TARANTINO_HAZELCAST_FAILURE_SECONDS} without a heartbeat, which goes every two seconds. Members removed
 * while frozen come back as a cluster of their own, which looks for the larger one to merge into every
 * {@code TARANTINO_HAZELCAST_FAILURE_SECONDS}, instead of Hazelcast's 300 s and then 120 s. Hazelcast's own
 * shutdown hook is off: the worker's hook stops the roles first, so the indexer can finish the batch it is writing. In
 * design {@code grid} it also holds the index maps, with {@code TARANTINO_GRID_BACKUPS} synchronous backups and no
 * indexes, runs the executor {@code tarantino-query} and logs its migrations and lost partitions.
 */
public final class HazelcastMembers {

    private static final String HEARTBEAT_INTERVAL_SECONDS = "2";
    private static final String FAILURE_DETECTOR = "deadline";
    private static final int QUEUE_BACKUPS = 1;
    private static final List<String> QUEUES = List.of(MessagingContracts.BOOKS_TO_DOWNLOAD, MessagingContracts.BOOKS_TO_INDEX);

    private HazelcastMembers() {
    }

    /** Starts this worker's member in the background (SPEC §2.4). */
    public static EmbeddedMember start(TarantinoConfig tarantino) {
        return EmbeddedMember.start(config(tarantino), tarantino.queueTake(), tarantino.takeTimeout());
    }

    static Config config(TarantinoConfig tarantino) {
        return config(tarantino, new GridLog(tarantino.identity()));
    }

    /** The configuration whose grid events go to {@code gridLog}. */
    static Config config(TarantinoConfig tarantino, GridLog gridLog) {
        Config config = new Config().setClusterName(tarantino.hazelcastCluster())
                .setProperty(HazelcastContracts.LOGGING_TYPE, HazelcastContracts.SLF4J)
                .setProperty(ClusterProperty.SHUTDOWNHOOK_ENABLED.getName(), Boolean.FALSE.toString())
                .setProperty(ClusterProperty.HEARTBEAT_FAILURE_DETECTOR_TYPE.getName(), FAILURE_DETECTOR)
                .setProperty(ClusterProperty.HEARTBEAT_INTERVAL_SECONDS.getName(), HEARTBEAT_INTERVAL_SECONDS)
                .setProperty(ClusterProperty.MAX_NO_HEARTBEAT_SECONDS.getName(), failureSeconds(tarantino))
                .setProperty(ClusterProperty.MERGE_FIRST_RUN_DELAY_SECONDS.getName(), failureSeconds(tarantino))
                .setProperty(ClusterProperty.MERGE_NEXT_RUN_DELAY_SECONDS.getName(), failureSeconds(tarantino));
        config.getNetworkConfig()
                .setPort(tarantino.hazelcastPort())
                .setPortAutoIncrement(false)
                .setPublicAddress(tarantino.advertisedHost() + ":" + tarantino.hazelcastPort());
        JoinConfig join = config.getNetworkConfig().getJoin();
        join.getMulticastConfig().setEnabled(false);
        join.getTcpIpConfig().setEnabled(true).setMembers(new ArrayList<>(tarantino.hazelcastMembers()));
        config.getPartitionGroupConfig().setEnabled(true).setGroupType(PartitionGroupConfig.MemberGroupType.HOST_AWARE);
        QUEUES.forEach(queue -> config.addQueueConfig(new QueueConfig(queue).setBackupCount(QUEUE_BACKUPS)));
        config.getMemberAttributeConfig().setAttribute(MemberIdentity.WORKER_ID, tarantino.workerId())
                .setAttribute(MemberIdentity.NODE, tarantino.node());
        GridSerialization.register(config.getSerializationConfig());
        if (tarantino.indexDesign() == IndexDesign.GRID) {
            addGrid(config, tarantino, gridLog);
        }
        return config;
    }

    private static String failureSeconds(TarantinoConfig tarantino) {
        return String.valueOf(tarantino.hazelcastFailure().toSeconds());
    }

    private static void addGrid(Config config, TarantinoConfig tarantino, GridLog gridLog) {
        GridEventLog events = new GridEventLog(gridLog);
        List.of(GridContracts.everyPostingsMap(), GridContracts.everyMetadataMap()).forEach(map -> config.addMapConfig(
                new MapConfig(map).setBackupCount(tarantino.gridBackups()).setAsyncBackupCount(0)
                        .addMapPartitionLostListenerConfig(new MapPartitionLostListenerConfig(events))));
        config.addExecutorConfig(new ExecutorConfig(GridContracts.EXECUTOR, tarantino.gridExecutorThreads()));
        config.addListenerConfig(new ListenerConfig(events));
    }
}
