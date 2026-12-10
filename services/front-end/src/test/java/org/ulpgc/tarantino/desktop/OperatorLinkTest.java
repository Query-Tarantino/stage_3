package org.ulpgc.tarantino.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class OperatorLinkTest {
    @TempDir Path home;

    @Test void pairedOperatorsAcceptIndependentSelectionsWhileBothRunsAreInProgress() throws Exception {
        try(var a=new GroupNetwork(home.resolve("a"),"127.0.0.1",0);
            var b=new GroupNetwork(home.resolve("b"),"127.0.0.1",0);
            var panel=new GroupNetwork(home.resolve("panel"),"127.0.0.1",0)) {
            a.create("A"); b.create("B");
            var ga=a.assign("operator",List.of());
            var gb=b.assign("operator",List.of());
            var entered=new CountDownLatch(2);
            var done=new CountDownLatch(1);
            try(var first=new OperatorLink(home.resolve("a"),a,(name,input)->respond(ga,name,input,entered,done));
                var second=new OperatorLink(home.resolve("b"),b,(name,input)->respond(gb,name,input,entered,done));
                var controller=new OperatorLink(home.resolve("panel"),panel,(name,input)->null);
                var executor=Executors.newVirtualThreadPerTaskExecutor()) {
                assertThrows(Exception.class,()->controller.pair("A",a.invitation()));
                assertThrows(Exception.class,()->controller.pair("A",second.code(gb)));
                controller.pair("A",first.code(ga)); controller.pair("B",second.code(gb));
                var packA=TarantinoJson.mapper().valueToTree(Map.of("pack","comparison"));
                var packB=TarantinoJson.mapper().valueToTree(Map.of("pack","behaviour"));
                var activeA=executor.submit(()->controller.remote("A","start",packA));
                var activeB=executor.submit(()->controller.remote("B","start",packB));
                try { assertTrue(entered.await(5,TimeUnit.SECONDS)); } finally { done.countDown(); }
                assertEquals("A/comparison",activeA.get().asText());
                assertEquals("B/behaviour",activeB.get().asText());
            }
        }
    }

    private static Object respond(GroupRegistry.Group group,String operation,JsonNode input,CountDownLatch entered,CountDownLatch done) throws Exception {
        if (operation.equals("group")) return group;
        entered.countDown();
        if (!done.await(6,TimeUnit.SECONDS)) throw new IllegalStateException("Second operator timed out");
        return group.label()+"/"+input.required("pack").asText();
    }
}
