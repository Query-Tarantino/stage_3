package org.ulpgc.tarantino.desktop;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class GroupRegistryTest {
    @TempDir Path home;

    @Test void firstMemberHasNoSeatAndTwoClaimantsCannotOwnTheSameSeat() throws Exception {
        GroupRegistry registry = new GroupRegistry(home);
        assertNull(registry.group());
        var first = member("First");
        var second = member("Second");
        var group = registry.create("A",first,"key-one");
        assertNull(group.members().getFirst().seat());
        registry.join(group.id(),registry.invitation(),second,"key-two");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> claims = new ArrayList<>();
            for (var member : List.of(first,second)) claims.add(pool.submit(() -> {
                start.await();
                try { registry.assign(group.id(),member.id(),member==first?"key-one":"key-two","n1",List.of()); return true; }
                catch (IllegalStateException taken) { return false; }
            }));
            start.countDown();
            assertNotEquals(claims.getFirst().get(),claims.getLast().get());
        }
        assertEquals(registry.group(),new GroupRegistry(home).group());
        assertEquals(2,registry.group().members().size());
        assertTrue(registry.group().seat("n1").isPresent());
        assertThrows(SecurityException.class,()->registry.assign(group.id(),first.id(),"wrong","n4",List.of()));
    }

    @Test void fiveSeatsAndInvitationsAreScopedToOneGroup() throws Exception {
        var a = new GroupRegistry(home.resolve("a"));
        var b = new GroupRegistry(home.resolve("b"));
        var group = a.create("A",member("first"),"1");
        var other = b.create("B",member("first"),"2");
        assertThrows(SecurityException.class,()->a.join(group.id(),b.invitation(),member("other"),"key"));
        assertThrows(IllegalStateException.class,()->a.join(other.id(),a.invitation(),member("other"),"key"));
        for (int i=1;i<5;i++) a.join(group.id(),a.invitation(),member("PC "+i),"key"+i);
        assertThrows(IllegalStateException.class,()->a.join(group.id(),a.invitation(),member("sixth"),"six"));
        assertEquals(1,b.group().members().size());
    }

    @Test void twoAgentsJoinByCodeAndRecoverTheirGroupAfterRestart() throws Exception {
        try(var host = new GroupNetwork(home.resolve("a"),"127.0.0.1",0)) {
            var group = host.create("A");
            try(var client = new GroupNetwork(home.resolve("b"),"127.0.0.1",0)) {
                assertEquals(group.id(),client.join(host.invitation()).id());
                client.assign("n1",List.of("crawler","query"));
            }
            try(var restarted = new GroupNetwork(home.resolve("b"),"127.0.0.1",0)) {
                assertEquals(restarted.id(),restarted.group().seat("n1").orElseThrow().id());
                assertEquals(2,restarted.group().members().size());
            }
        }
    }

    private GroupRegistry.Member member(String name) {
        return new GroupRegistry.Member(UUID.randomUUID(),name,"127.0.0.1",null,List.of());
    }
}
