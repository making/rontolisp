// Uploads through a form on the Jakarta Servlet API: a page listing what was uploaded,
// with a form that uploads a file, which the servlet keeps with Part.write.
//
//   GET  /uploads/        -> 302 to /uploads/files
//   GET  /uploads/files   -> the HTML page: the files uploaded and the form
//   POST /uploads/files   -> each file of the form written as its own name, then 302 back
//                            to the page; 400 when the form holds no file
//
// Where Part.write puts a file is the container's business: the multipart configuration
// names the location "uploads" and the program the file's name. On Tomcat the location
// is a directory of the context's temporary directory, which the listener makes, as
// Tomcat refuses a location that is not there. On servlet-httpserver with
// servlet-httpserver-blobstore on the class path or the source path it is the container
// "uploads" of wasi:blobstore: under a JDK a directory of ./blobstore, in a component
// wasmCloud's store, on a Cloudflare Worker the R2 bucket bound as "uploads".
//
// The list on the page is in memory: what this instance took, as long as it lasts.
package uploads;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;

import am.ik.servlet.httpserver.ServletHttpServer;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebListener;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;

public class Uploads {

    // The name the list is kept under in the context, for every servlet to find.
    static final String UPLOADED = "uploads.uploaded";

    // Where the files go: a directory, or the container of a blob store.
    static final String LOCATION = "uploads";

    record Upload(String name, long size, String type) {
    }

    // What was uploaded, in order, shared by the requests.
    static class Uploaded {

        private final List<Upload> uploads = new ArrayList<>();

        synchronized void add(Upload upload) {
            this.uploads.add(upload);
        }

        synchronized List<Upload> all() {
            return new ArrayList<>(this.uploads);
        }

        static Uploaded of(ServletContext context) {
            return (Uploaded) context.getAttribute(UPLOADED);
        }

    }

    // The page and the form posting to it: files of 10 MiB at most, in memory up to 1 MiB.
    @WebServlet("/files")
    @MultipartConfig(location = LOCATION, fileSizeThreshold = 1 << 20, maxFileSize = 10 << 20,
            maxRequestSize = 11 << 20)
    public static class Files extends HttpServlet {

        @Override
        protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
            response.setContentType("text/html;charset=UTF-8");
            PrintWriter out = response.getWriter();
            out.println("<!doctype html>");
            out.println("<title>Uploads</title>");
            out.println("<h1>Uploads</h1>");
            out.println("<ul>");
            for (Upload upload : Uploaded.of(getServletContext()).all()) {
                out.println("<li><b>" + html(upload.name()) + "</b> " + upload.size() + " bytes, "
                        + html(upload.type()) + "</li>");
            }
            out.println("</ul>");
            out.println("<form method=\"post\" action=\"files\" enctype=\"multipart/form-data\">");
            out.println("<input type=\"file\" name=\"file\" multiple> <button>Upload</button>");
            out.println("</form>");
        }

        @Override
        protected void doPost(HttpServletRequest request, HttpServletResponse response)
                throws IOException, ServletException {
            // a file name outside ASCII, as a browser sends it
            request.setCharacterEncoding("UTF-8");
            Uploaded uploaded = Uploaded.of(getServletContext());
            int written = 0;
            for (Part part : request.getParts()) {
                String name = fileName(part);
                if (name != null) {
                    part.write(name);
                    uploaded.add(new Upload(name, part.getSize(),
                            part.getContentType() == null ? "application/octet-stream" : part.getContentType()));
                    written++;
                }
            }
            if (written == 0) {
                response.sendError(HttpServletResponse.SC_BAD_REQUEST, "a file, please");
                return;
            }
            // relative to this path: the page again (Post/Redirect/Get)
            response.sendRedirect("files");
        }

    }

    // The name a part is kept as: the last name of the path the browser sent, or null for
    // a part that is no file, or an input left empty.
    static String fileName(Part part) {
        String submitted = part.getSubmittedFileName();
        if (submitted == null) {
            return null;
        }
        String name = submitted.substring(Math.max(submitted.lastIndexOf('/'), submitted.lastIndexOf('\\')) + 1);
        return name.isEmpty() || name.equals(".") || name.equals("..") ? null : name;
    }

    // The context root: the page is at files, a path from the root.
    @WebServlet("")
    public static class Home extends HttpServlet {

        @Override
        protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
            response.sendRedirect(request.getContextPath() + "/files");
        }

    }

    // The start of the application: the list, and, where the container has a temporary
    // directory of the context (Tomcat), the directory of the location in it.
    @WebListener
    public static class Application implements ServletContextListener {

        @Override
        public void contextInitialized(ServletContextEvent event) {
            ServletContext context = event.getServletContext();
            context.setAttribute(UPLOADED, new Uploaded());
            if (context.getAttribute(ServletContext.TEMPDIR) instanceof File temporary) {
                new File(temporary, LOCATION).mkdirs();
            }
        }

    }

    static String html(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    // Serves the application on servlet-httpserver, at the port of the PORT environment
    // variable (8080 without one): the server discovers the annotated classes itself.
    public static void main(String[] args) throws Exception {
        String port = System.getenv("PORT");
        ServletHttpServer server = ServletHttpServer.builder()
            .port(port == null ? 8080 : Integer.parseInt(port))
            .contextPath("/uploads")
            .discover()
            .start();
        System.out.println("Listening on http://localhost:" + server.port() + "/uploads/");
    }

}
