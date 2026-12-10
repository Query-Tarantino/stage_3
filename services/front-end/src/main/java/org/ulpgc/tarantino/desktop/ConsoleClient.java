package org.ulpgc.tarantino.desktop;

import java.net.URI;
import java.net.http.*;
import java.nio.file.*;

public final class ConsoleClient {
    private ConsoleClient() {}
    public static void run(Path home,String[] args) throws Exception {
        if (args.length<2 || args.length>3 || !args[1].matches("[a-z]+(\\?[0-9a-f-]+)?"))
            throw new IllegalArgumentException("--cli operation [JSON]");
        URI origin=URI.create(Files.readString(home.resolve("console.url")).strip());
        if (!"127.0.0.1".equals(origin.getHost()) || !"http".equals(origin.getScheme())) throw new IllegalStateException("Invalid console address");
        var request=HttpRequest.newBuilder(origin.resolve("/api/"+args[1]));
        if (args.length==3) request.header("Origin",origin.toString()).header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(args[2]));
        try(var client=HttpClient.newHttpClient()) {
            var response=client.send(request.build(),HttpResponse.BodyHandlers.ofString());
            if (response.statusCode()!=200) throw new IllegalStateException(response.body());
            System.out.println(response.body());
        }
    }
}
