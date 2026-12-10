package org.ulpgc.tarantino.desktop;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Builds, starts and checks the native application before wrapping it in an installer. */
public final class PackageDesktop {
    private PackageDesktop() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !args[1].matches("[0-9a-f]{40}"))
            throw new IllegalArgumentException("Expected repository root and full source commit");
        Path root = Path.of(args[0]).toAbsolutePath().normalize();
        Path target = root.resolve("devops/delivery/target");
        Files.createDirectories(target);
        Path staging = Files.createTempDirectory(target,"package-");
        Path input = Files.createDirectory(staging.resolve("input"));
        for (String name : List.of("workload","api","cluster/timing.env","cluster/mongo","cluster/gateway",
                "cluster/configurations","cluster/designs","cluster/resources.env",".dockerignore","Dockerfile",
                "docker-compose.dev.yml","bench/Dockerfile","worker/target/worker-1.0-SNAPSHOT.jar",
                "services/control/target/control-1.0-SNAPSHOT.jar","bench/target/bench-1.0-SNAPSHOT.jar",
                "checks/expected.json","checks/target/checks-1.0-SNAPSHOT.jar")) copy(root,input,name);
        Files.writeString(input.resolve("image-tag.txt"),args[1]);
        Files.copy(root.resolve("services/front-end/target/front-end-1.0-SNAPSHOT.jar"),input.resolve("console.jar"));
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String type = os.contains("mac") ? "dmg" : os.contains("windows") ? "msi" : "deb";
        String tool = Path.of(System.getProperty("java.home"),"bin",type.equals("msi")?"jpackage.exe":"jpackage").toString();
        List<String> common = List.of("--name","QueryTarantino","--vendor","Query Tarantino","--app-version","1.0.0");
        var build = new ArrayList<>(List.of(tool,"--type","app-image","--dest",staging.toString(),"--input",input.toString(),
            "--main-jar","console.jar","--add-modules","java.se,jdk.httpserver,jdk.crypto.ec,jdk.unsupported,jdk.management",
            "--jlink-options","--strip-debug --no-header-files --no-man-pages"));
        build.addAll(common);
        run(build);
        Path app = staging.resolve(type.equals("dmg")?"QueryTarantino.app":"QueryTarantino");
        Path launcher = app.resolve(switch(type) {
            case "dmg" -> "Contents/MacOS/QueryTarantino";
            case "msi" -> "QueryTarantino.exe";
            default -> "bin/QueryTarantino";
        });
        smoke(launcher, staging.resolve("test-profile"));
        Path out = Files.createDirectory(staging.resolve("installer"));
        var wrap = new ArrayList<>(List.of(tool,"--type",type,"--dest",out.toString(),"--app-image",app.toString()));
        wrap.addAll(common);
        if (type.equals("msi")) wrap.addAll(List.of("--win-menu","--win-shortcut","--win-per-user-install"));
        if (type.equals("deb")) wrap.add("--linux-shortcut");
        run(wrap);
        Path dist = target.resolve("dist");
        Files.createDirectories(dist);
        String platform = type.equals("dmg")?"macOS":type.equals("deb")?"Linux":"Windows";
        Path named = dist.resolve("QueryTarantino-"+platform+"-"+System.getProperty("os.arch")+"-"+args[1].substring(0,8)+"."+type);
        try (var files=Files.list(out)) {
            Files.move(files.filter(p -> p.toString().endsWith("."+type)).findFirst().orElseThrow(),named,StandardCopyOption.REPLACE_EXISTING);
        }
        var hash = MessageDigest.getInstance("SHA-256");
        try (var stream = new DigestInputStream(Files.newInputStream(named),hash)) { stream.transferTo(OutputStream.nullOutputStream()); }
        Files.writeString(dist.resolve(named.getFileName()+".sha256"),HexFormat.of().formatHex(hash.digest())+"  "+named.getFileName()+"\n");
        verifyInstaller(type,named,staging);
    }

    private static void verifyInstaller(String type,Path installer,Path staging) throws Exception {
        Path install=Files.createDirectory(staging.resolve("installed"));
        switch(type) {
            case "dmg" -> {
                run(List.of("hdiutil","attach","-nobrowse","-readonly","-mountpoint",install.toString(),installer.toString()));
                try { smoke(install.resolve("QueryTarantino.app/Contents/MacOS/QueryTarantino"),staging.resolve("installed-profile")); }
                finally { run(List.of("hdiutil","detach",install.toString())); }
            }
            case "deb" -> {
                run(List.of("dpkg-deb","--extract",installer.toString(),install.toString()));
                smoke(findLauncher(install,"QueryTarantino","bin"),staging.resolve("installed-profile"));
            }
            case "msi" -> {
                run(List.of("msiexec","/a",installer.toString(),"/qn","TARGETDIR="+install));
                smoke(findLauncher(install,"QueryTarantino.exe",null),staging.resolve("installed-profile"));
            }
            default -> throw new IllegalArgumentException(type);
        }
    }

    private static Path findLauncher(Path install,String name,String parent) throws IOException {
        try(var entries=Files.walk(install)) {
            return entries.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().equals(name)
                && (parent==null || p.getParent().getFileName().toString().equals(parent))).findFirst().orElseThrow();
        }
    }

    private static void run(List<String> cmd) throws Exception {
        if (new ProcessBuilder(cmd).inheritIO().start().waitFor()!=0) throw new IOException(cmd.getFirst()+" failed");
    }

    private static void smoke(Path launcher, Path profile) throws Exception {
        var builder = new ProcessBuilder(launcher.toString(),"--no-browser").inheritIO();
        builder.environment().put("TARANTINO_DESKTOP_HOME",profile.toString());
        builder.environment().put("TARANTINO_DESKTOP_HOST","127.0.0.1");
        builder.environment().put("TARANTINO_PEER_PORT","0");
        Process process = builder.start();
        try (var http = HttpClient.newHttpClient()) {
            Path address = profile.resolve("console.url");
            Instant limit = Instant.now().plusSeconds(45);
            while (!Files.exists(address) && process.isAlive() && Instant.now().isBefore(limit)) Thread.sleep(100);
            URI uri = URI.create(Files.readString(address));
            var request = HttpRequest.newBuilder(uri.resolve("/api/state")).timeout(Duration.ofSeconds(5)).GET().build();
            var response = http.send(request,HttpResponse.BodyHandlers.ofString());
            if (response.statusCode()!=200 || !response.body().contains("\"configured\":false"))
                throw new IOException("Fresh installer state: "+response.body());
            var html = http.send(HttpRequest.newBuilder(uri).GET().build(),HttpResponse.BodyHandlers.ofString());
            if (html.statusCode()!=200 || !html.body().contains("Biblioteca")) throw new IOException("Console page missing");
            System.out.println("Native launcher opened its console with a fresh machine profile");
        } finally {
            process.destroy();
            if (!process.waitFor(5,TimeUnit.SECONDS)) { process.destroyForcibly(); process.waitFor(); }
        }
    }

    private static void copy(Path root,Path input,String name) throws IOException {
        try (var paths=Files.walk(root.resolve(name))) {
            for (Path path : paths.toList()) {
                Path out=input.resolve(root.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(out);
                else { Files.createDirectories(out.getParent()); Files.copy(path,out); }
            }
        }
    }
}
