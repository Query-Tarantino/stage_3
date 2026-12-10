package org.ulpgc.tarantino.devops.core.commands;

/** A job that changes a group's deployment was refused because another one holds the group's lock (SPEC §14.2). */
public final class GroupBusyException extends RuntimeException {

    private final String holder;

    public GroupBusyException(String group, String holder) {
        super("Group " + group + " is busy with job " + holder);
        this.holder = holder;
    }

    public String holder() {
        return holder;
    }
}
