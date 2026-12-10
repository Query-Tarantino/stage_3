package org.ulpgc.tarantino.desktop;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** Fills the portable HTTP corpus cache with the first downloadable candidate books, in input order. */
public final class CorpusFetch {
    private static final Pattern START=Pattern.compile("\\*\\*\\* ?START OF (THE|THIS) PROJECT GUTENBERG EBOOK");
    private static final Pattern END=Pattern.compile("\\*\\*\\* ?END OF (THE|THIS) PROJECT GUTENBERG EBOOK");
    private static final String MIRROR="https://mirror.cs.odu.edu/gutenberg-epub/";
    public static void main(String[] args) throws Exception {
        if(args.length<1 || args.length>3) throw new IllegalArgumentException("Expected candidate file [count or all] [benchmarks directory]");
        var ids=Files.readAllLines(Path.of(args[0])).stream().map(String::strip).filter(s->!s.isEmpty()).distinct().toList();
        if (ids.stream().anyMatch(s->!s.matches("[1-9][0-9]*"))) throw new IOException("Invalid candidate ID");
        int count=args.length>1 && !args[1].equals("all") && !args[1].isBlank()?Integer.parseInt(args[1]):ids.size();
        if(count<1 || count>ids.size()) throw new IllegalArgumentException("Invalid corpus length");
        Path root=Path.of(args.length>2?args[2]:"benchmarks").toAbsolutePath();
        Path cache=Files.createDirectories(root.resolve("cache"));
        Path mirror=Files.createDirectories(root.resolve("mirror"));
        try(var channel=FileChannel.open(cache.resolve("http.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            var lock=channel.lock();var client=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(15)).build();var pool=Executors.newFixedThreadPool(8)) {
            var skippedFile=cache.resolve("skipped.txt");
            var skipped=Files.exists(skippedFile)?new HashSet<>(Files.readAllLines(skippedFile)):new HashSet<String>();
            var selected=new LinkedHashSet<String>();
            var candidates=ids.iterator();
            while(selected.size()<count && candidates.hasNext()) {
                var batch=new LinkedHashMap<String,Future<Boolean>>();
                while(candidates.hasNext() && batch.size()<Math.min(8,count-selected.size())) {
                    String id=candidates.next();
                    if(!skipped.contains(id)) batch.put(id,pool.submit(()->fetch(client,cache,id)));
                }
                for(var item:batch.entrySet()) {
                    String id=item.getKey();
                    if(!item.getValue().get()) {
                        if (skipped.add(id)) Files.writeString(skippedFile,id+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                        continue;
                    }
                    Path source=cache.resolve(id+".txt");
                    Path target=Files.createDirectories(mirror.resolve(id)).resolve("pg"+id+".txt");
                    Path temp=Files.createTempFile(target.getParent(),"book-",".tmp");
                    try {
                        Files.copy(source,temp,StandardCopyOption.REPLACE_EXISTING);
                        move(temp,target);
                    } finally { Files.deleteIfExists(temp); }
                    selected.add(id);
                }
            }
            if(selected.size()<count) throw new IOException("Only "+selected.size()+" of "+count+" books are available");
            try(var entries=Files.list(mirror)) {
                for(Path dir:entries.filter(p->Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)).toList()) {
                    String id=dir.getFileName().toString();
                    if(!id.matches("[1-9][0-9]*") || selected.contains(id)) continue;
                    Files.deleteIfExists(dir.resolve("pg"+id+".txt"));
                    try(var children=Files.list(dir)) {
                        if(children.findAny().isPresent()) throw new IOException("Additional files in unselected mirror directory "+dir);
                    }
                    Files.delete(dir);
                }
            }
            System.out.println("Corpus ready: "+selected.size()+" books in "+mirror);
        }
    }

    private static boolean fetch(HttpClient http,Path cache,String id) throws Exception {
        Path book=cache.resolve(id+".txt");
        if(Files.isRegularFile(book) && valid(book)) return true;
        var req=HttpRequest.newBuilder(URI.create(MIRROR+id+"/pg"+id+".txt")).timeout(Duration.ofSeconds(60)).GET().build();
        IOException last=null;
        for(int attempt=0;attempt<4;attempt++) {
            Path temp=Files.createTempFile(cache,id+"-",".part");
            try {
                var response=http.send(req,HttpResponse.BodyHandlers.ofFile(temp));
                if(response.statusCode()==404) return false;
                if(response.statusCode()!=200) throw new IOException("Book "+id+" HTTP "+response.statusCode());
                if(!valid(temp)) return false;
                move(temp,book);
                return true;
            } catch(IOException e) { last=e; }
            finally { Files.deleteIfExists(temp); }
            if(attempt<3) Thread.sleep(Duration.ofSeconds(2L<<attempt));
        }
        throw last;
    }

    private static boolean valid(Path path) throws IOException {
        boolean start=false;
        try(var reader=new BufferedReader(new InputStreamReader(Files.newInputStream(path),java.nio.charset.StandardCharsets.ISO_8859_1))) {
            String line;while((line=reader.readLine())!=null) {
                if(!start) start=START.matcher(line).find();
                else if(END.matcher(line).find()) return true;
            }
        }
        return false;
    }
    private static void move(Path from,Path to) throws IOException {
        try { Files.move(from,to,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
        catch(AtomicMoveNotSupportedException unsupported) { Files.move(from,to,StandardCopyOption.REPLACE_EXISTING); }
    }
}
