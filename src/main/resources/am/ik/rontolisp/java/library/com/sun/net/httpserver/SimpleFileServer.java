// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// A server of a directory's files, its handler and the filter writing a line for each
// exchange. What each answer holds -- the path below a context that is resolved and how,
// the page of a path not found, the listing of a directory and its redirect, the methods
// refused and how, the type of each extension -- and the filter's lines are a JDK 25's
// answers to probes, none of it in the API specification.
package com.sun.net.httpserver;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import rontolisp.internal.Dates;
import rontolisp.internal.HttpServing;

public final class SimpleFileServer {

    private SimpleFileServer() {
    }

    public enum OutputLevel {
        NONE, INFO, VERBOSE
    }

    public static HttpServer createFileServer(InetSocketAddress addr, Path rootDirectory, OutputLevel outputLevel) {
        if (addr == null || outputLevel == null) {
            throw new NullPointerException();
        }
        HttpHandler handler = createFileHandler(rootDirectory);
        HttpServer server;
        try {
            server = HttpServer.create(addr, 0);
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
        HttpContext context = server.createContext("/", handler);
        if (outputLevel != OutputLevel.NONE) {
            // the standard output of the moment the server is made
            context.getFilters().add(createOutputFilter(System.out, outputLevel));
        }
        return server;
    }

    public static HttpHandler createFileHandler(Path rootDirectory) {
        if (rootDirectory == null) {
            throw new NullPointerException();
        }
        Path root = rootDirectory.normalize();
        if (!Files.exists(root)) {
            throw new IllegalArgumentException("Path does not exist: " + root);
        }
        if (!root.isAbsolute()) {
            throw new IllegalArgumentException("Path is not absolute: " + root);
        }
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("Path is not a directory: " + root);
        }
        return new Served(root);
    }

    public static Filter createOutputFilter(OutputStream out, OutputLevel outputLevel) {
        if (out == null || outputLevel == null) {
            throw new NullPointerException();
        }
        if (outputLevel == OutputLevel.NONE) {
            throw new IllegalArgumentException("Not a valid outputLevel: " + outputLevel);
        }
        return new Logged(out, outputLevel);
    }

    /** The attribute an exchange is given: the path a request resolved to. */
    private static final String RESOLVED = "request-path";

    private static final String UNRESOLVED = "could not resolve request URI path";

    private static final String PAGE = "<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"utf-8\"/>\n</head>\n<body>\n";

    private static final String[] DAYS = { "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat" };

    private static final String[] MONTHS = { "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov",
            "Dec" };

    /** The files of a directory, as GET and HEAD ask them. */
    private static final class Served implements HttpHandler {

        private final Path root;

        Served(Path root) {
            this.root = root;
        }

        public void handle(HttpExchange exchange) throws IOException {
            String method = exchange.getRequestMethod();
            boolean head = method.equals("HEAD");
            if (!head && !method.equals("GET")) {
                if (known(method)) {
                    exchange.getResponseHeaders().set("Allow", "HEAD, GET");
                    exchange.sendResponseHeaders(405, -1);
                }
                else {
                    exchange.sendResponseHeaders(501, -1);
                }
                exchange.close();
                return;
            }
            String path = exchange.getRequestURI().getPath();
            Path found = resolved(exchange.getHttpContext().getPath(), path);
            exchange.setAttribute(RESOLVED, found == null ? UNRESOLVED : found.toString());
            if (found == null || !servable(found)) {
                missing(exchange, path, head);
            }
            else if (!Files.isDirectory(found)) {
                if (path.endsWith("/")) {
                    missing(exchange, path, head);
                }
                else {
                    file(exchange, found, head);
                }
            }
            else if (!path.endsWith("/")) {
                String query = exchange.getRequestURI().getRawQuery();
                exchange.getResponseHeaders()
                    .set("Location", exchange.getRequestURI().getRawPath() + "/" + (query == null ? "" : "?" + query));
                exchange.sendResponseHeaders(301, -1);
                exchange.close();
            }
            else {
                Path index = found.resolve("index.html");
                if (!Files.exists(index)) {
                    index = found.resolve("index.htm");
                }
                if (Files.exists(index)) {
                    file(exchange, index, head);
                }
                else {
                    listing(exchange, found, path, head);
                }
            }
        }

        /** The methods of HTTP's specifications this handler refuses as not allowed. */
        private static boolean known(String method) {
            return switch (method) {
                case "POST", "PUT", "DELETE", "OPTIONS", "TRACE", "PATCH", "CONNECT" -> true;
                default -> false;
            };
        }

        /**
         * The path a request's path names below its context: each name below the root in
         * turn, every one of them there, readable, neither hidden nor a link, and no name
         * a dot or two; null where any is not. The names are what String.split answers,
         * so an empty name -- a slash the rest starts with, or two together -- is the
         * directory reached so far, asked again.
         */
        private Path resolved(String context, String path) throws IOException {
            if (!path.startsWith(context)) {
                return null;
            }
            String rest = path.substring(context.length());
            if (!context.endsWith("/") && !rest.isEmpty() && !rest.startsWith("/")) {
                return null;
            }
            Path at = root;
            for (String name : rest.split("/")) {
                if (name.equals(".") || name.equals("..")) {
                    return null;
                }
                at = at.resolve(name);
                if (!servable(at)) {
                    return null;
                }
            }
            return at;
        }

        private static boolean servable(Path path) throws IOException {
            return Files.exists(path) && !Files.isSymbolicLink(path) && !Files.isHidden(path) && Files.isReadable(path);
        }

        private static void file(HttpExchange exchange, Path file, boolean head) throws IOException {
            Headers fields = exchange.getResponseHeaders();
            fields.set("Content-type", type(file.getFileName().toString()));
            fields.set("Last-modified", modified(file));
            if (head) {
                fields.set("Content-length", Long.toString(Files.size(file)));
                exchange.sendResponseHeaders(200, -1);
            }
            else {
                byte[] octets = Files.readAllBytes(file);
                // an empty file goes in chunks, as a length of 0 says
                exchange.sendResponseHeaders(200, octets.length);
                exchange.getResponseBody().write(octets);
            }
            exchange.close();
        }

        private static void missing(HttpExchange exchange, String path, boolean head) throws IOException {
            page(exchange, 404, PAGE + "<h1>File not found</h1>\n<p>" + escaped(path) + "</p>\n</body>\n</html>\n", null, head);
        }

        private static void listing(HttpExchange exchange, Path directory, String path, boolean head)
                throws IOException {
            StringBuilder page = new StringBuilder(PAGE).append("<h1>Directory listing for ")
                .append(escaped(path))
                .append("</h1>\n<ul>\n");
            List<Path> entries;
            try (Stream<Path> listed = Files.list(directory)) {
                entries = listed.toList();
            }
            for (Path entry : entries) {
                if (servable(entry)) {
                    String name = entry.getFileName().toString();
                    String slash = Files.isDirectory(entry) ? "/" : "";
                    page.append("<li><a href=\"")
                        .append(encoded(name))
                        .append(slash)
                        .append("\">")
                        .append(escaped(name + slash))
                        .append("</a></li>\n");
                }
            }
            page(exchange, 200, page.append("</ul>\n</body>\n</html>\n").toString(), modified(directory), head);
        }

        private static void page(HttpExchange exchange, int status, String text, String modified, boolean head)
                throws IOException {
            byte[] octets = text.getBytes(StandardCharsets.UTF_8);
            Headers fields = exchange.getResponseHeaders();
            fields.set("Content-type", "text/html; charset=UTF-8");
            if (modified != null) {
                fields.set("Last-modified", modified);
            }
            if (head) {
                fields.set("Content-length", Integer.toString(octets.length));
                exchange.sendResponseHeaders(status, -1);
            }
            else {
                exchange.sendResponseHeaders(status, octets.length);
                exchange.getResponseBody().write(octets);
            }
            exchange.close();
        }

        private static String modified(Path path) throws IOException {
            long seconds = Math.floorDiv(Files.getLastModifiedTime(path).toMillis(), 1000L);
            return written(seconds, false);
        }
    }

    /** A text in a page: the five marks of HTML and the slash as references. */
    private static String escaped(String text) {
        StringBuilder made = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> made.append("&amp;");
                case '<' -> made.append("&lt;");
                case '>' -> made.append("&gt;");
                case '"' -> made.append("&quot;");
                case '\'' -> made.append("&#x27;");
                case '/' -> made.append("&#x2F;");
                default -> made.append(c);
            }
        }
        return made.toString();
    }

    /** A name in a link: every octet of its UTF-8 that RFC 3986's pchar does not allow, percent-encoded. */
    private static String encoded(String name) {
        StringBuilder made = new StringBuilder(name.length());
        for (byte octet : name.getBytes(StandardCharsets.UTF_8)) {
            int c = octet & 0xff;
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || "-._~!$&'()*+,;=:@".indexOf(c) >= 0) {
                made.append((char) c);
            }
            else {
                made.append('%').append("0123456789ABCDEF".charAt(c >> 4)).append("0123456789ABCDEF".charAt(c & 15));
            }
        }
        return made.toString();
    }

    /** The type of a file by its last extension, whatever its case. */
    private static String type(String name) {
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase();
        return switch (extension) {
            case "bz2" -> "application/bz2";
            case "gz" -> "application/gzip";
            case "jar" -> "application/java-archive";
            case "json" -> "application/json";
            case "doc" -> "application/msword";
            case "oda" -> "application/oda";
            case "pdf" -> "application/pdf";
            case "ai", "eps", "ps" -> "application/postscript";
            case "rtf" -> "application/rtf";
            case "xls" -> "application/vnd.ms-excel";
            case "ppt" -> "application/vnd.ms-powerpoint";
            case "odp" -> "application/vnd.oasis.opendocument.presentation";
            case "ods" -> "application/vnd.oasis.opendocument.spreadsheet";
            case "odt" -> "application/vnd.oasis.opendocument.text";
            case "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "rar" -> "application/vnd.rar";
            case "wasm" -> "application/wasm";
            case "7z" -> "application/x-7z-compressed";
            case "bcpio" -> "application/x-bcpio";
            case "cpio" -> "application/x-cpio";
            case "dvi" -> "application/x-dvi";
            case "gtar" -> "application/x-gtar";
            case "hdf" -> "application/x-hdf";
            case "latex" -> "application/x-latex";
            case "cdf", "nc" -> "application/x-netcdf";
            case "sh", "shar" -> "application/x-shar";
            case "sv4cpio" -> "application/x-sv4cpio";
            case "sv4crc" -> "application/x-sv4crc";
            case "tar" -> "application/x-tar";
            case "tex" -> "application/x-tex";
            case "texi", "texinfo" -> "application/x-texinfo";
            case "roff", "t", "tr" -> "application/x-troff";
            case "man" -> "application/x-troff-man";
            case "me" -> "application/x-troff-me";
            case "ms" -> "application/x-troff-ms";
            case "avi" -> "application/x-troff-msvideo";
            case "ustar" -> "application/x-ustar";
            case "src" -> "application/x-wais-source";
            case "xml" -> "application/xml";
            case "zip" -> "application/zip";
            case "aac" -> "audio/aac";
            case "au", "snd" -> "audio/basic";
            case "flac" -> "audio/flac";
            case "m4a" -> "audio/mp4";
            case "mp2", "mp3" -> "audio/mpeg";
            case "oga", "ogg", "opus", "spx" -> "audio/ogg";
            case "aif", "aifc", "aiff" -> "audio/x-aiff";
            case "wav" -> "audio/x-wav";
            case "bmp" -> "image/bmp";
            case "gif" -> "image/gif";
            case "ief" -> "image/ief";
            case "jfif", "jpe", "jpeg", "jpg" -> "image/jpeg";
            case "png" -> "image/png";
            case "svg", "svgz" -> "image/svg+xml";
            case "tif", "tiff" -> "image/tiff";
            case "fpx" -> "image/vnd.fpx";
            case "webp" -> "image/webp";
            case "ras" -> "image/x-cmu-rast";
            case "pnm" -> "image/x-portable-anymap";
            case "pbm" -> "image/x-portable-bitmap";
            case "pgm" -> "image/x-portable-graymap";
            case "ppm" -> "image/x-portable-pixmap";
            case "rgb" -> "image/x-rgb";
            case "xbm", "xpm" -> "image/x-xbitmap";
            case "xwd" -> "image/x-xwindowdump";
            case "css" -> "text/css";
            case "csv" -> "text/csv";
            case "htm", "html" -> "text/html";
            case "js" -> "text/javascript";
            case "markdown", "md" -> "text/markdown";
            case "c", "c++", "cc", "el", "h", "java", "php", "pl", "py", "text", "txt" -> "text/plain";
            case "tsv" -> "text/tab-separated-values";
            case "etx" -> "text/x-setext";
            case "m4v", "mp4" -> "video/mp4";
            case "mpe", "mpeg", "mpg" -> "video/mpeg";
            case "ogv" -> "video/ogg";
            case "mov", "qt" -> "video/quicktime";
            case "webm" -> "video/webm";
            case "movie", "mv" -> "video/x-sgi-movie";
            default -> "application/octet-stream";
        };
    }

    /**
     * An instant in seconds as a field of HTTP writes it, in GMT: the day of the month in
     * two digits where a response's Date has it so, as few as it takes in Last-modified.
     */
    private static String written(long seconds, boolean twoDigits) {
        long day = Math.floorDiv(seconds, 86400L);
        long time = Math.floorMod(seconds, 86400L);
        long[] date = Dates.civil(day);
        return DAYS[(int) Math.floorMod(day + 4, 7L)] + ", " + (twoDigits ? Dates.two(date[2]) : String.valueOf(date[2]))
                + " " + MONTHS[(int) date[1] - 1] + " " + year(date[0]) + " " + Dates.two(time / 3600) + ":"
                + Dates.two(time / 60 % 60) + ":" + Dates.two(time % 60) + " GMT";
    }

    private static String year(long year) {
        String digits = String.valueOf(year);
        return "0000".substring(Math.min(4, digits.length())) + digits;
    }

    /** A line for each exchange once the filters after it and the handler returned. */
    private static final class Logged extends Filter {

        private final OutputStream out;

        private final OutputLevel level;

        Logged(OutputStream out, OutputLevel level) {
            this.out = out;
            this.level = level;
        }

        public String description() {
            return "HttpExchange OutputFilter (outputLevel: " + level + ")";
        }

        public void doFilter(HttpExchange exchange, Chain chain) throws IOException {
            try {
                chain.doFilter(exchange);
            }
            catch (IOException failed) {
                failed(failed);
                throw failed;
            }
            catch (RuntimeException failed) {
                failed(failed);
                throw failed;
            }
            catch (Error failed) {
                failed(failed);
                throw failed;
            }
            line(exchange.getRemoteAddress().getHostString() + " - - [" + now() + "] \"" + exchange.getRequestMethod()
                    + " " + exchange.getRequestURI() + " " + exchange.getProtocol() + "\" " + exchange.getResponseCode()
                    + " -");
            if (level != OutputLevel.VERBOSE) {
                return;
            }
            Object resolved = exchange.getAttribute(RESOLVED);
            if (resolved != null) {
                line("Resource requested: " + resolved);
            }
            fields("> ", exchange.getRequestHeaders());
            line(">");
            fields("< ", HttpServing.sent(exchange, written(Math.floorDiv(System.currentTimeMillis(), 1000L), true)));
            line("<");
        }

        private void failed(Throwable thrown) throws IOException {
            line("Error: server exchange handling failed: " + thrown.getMessage());
        }

        private void fields(String mark, Headers fields) throws IOException {
            for (Map.Entry<String, List<String>> field : fields.entrySet()) {
                StringBuilder values = new StringBuilder();
                for (Iterator<String> each = field.getValue().iterator(); each.hasNext();) {
                    values.append(each.next()).append(each.hasNext() ? ", " : "");
                }
                line(mark + field.getKey() + ": " + values);
            }
        }

        private void line(String text) throws IOException {
            out.write((text + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        /** The time of the host's zone, its offset in hours and minutes. */
        private static String now() {
            long[] fields = Dates.gregorianFields(System.currentTimeMillis());
            long offset = fields[8] / 60;
            return Dates.two(fields[2]) + "/" + MONTHS[(int) fields[1] - 1] + "/" + year(fields[0]) + ":"
                    + Dates.two(fields[4]) + ":" + Dates.two(fields[5]) + ":" + Dates.two(fields[6]) + " "
                    + (offset < 0 ? "-" : "+") + Dates.two(Math.abs(offset) / 60) + Dates.two(Math.abs(offset) % 60);
        }
    }
}
