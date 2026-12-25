package ru.adops.app;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.regex.Pattern;

/** Lighthouse upload only: reject form/multipart/compressed requests before CSRF or multipart parsing can read them. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
final class LighthouseUploadFilter extends OncePerRequestFilter {
    static final String PREVIEWS="lighthouse-report-import-previews", IMPORTS="lighthouse-report-imports";
    private static final String UUID_RE="[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String FAMILY="(?:"+PREVIEWS+"|"+IMPORTS+")";
    private static final Pattern CANDIDATE=Pattern.compile("/api/v1/projects/[^/]+/"+FAMILY+"(?:/.*)?");
    private static final Pattern CANONICAL=Pattern.compile("/api/v1/projects/"+UUID_RE+"/"+FAMILY+"(?:/"+UUID_RE+")?");
    private static final Pattern CANONICAL_POST=Pattern.compile("/api/v1/projects/"+UUID_RE+"/"+FAMILY);
    private static String rawPath(HttpServletRequest request){
        String path=request.getRequestURI(),context=request.getContextPath();
        return path!=null&&context!=null&&path.startsWith(context)?path.substring(context.length()):path;
    }
    private static boolean candidate(String path){
        if(path==null)return false;
        if(CANDIDATE.matcher(path).matches())return true;
        try{
            String decoded=URI.create(path).getPath();
            if(decoded==null)return false;
            // Deliberately recognize aliases, never accept them. Strict Spring firewall also rejects unsafe paths.
            var segments=new ArrayDeque<String>();
            for(String segment:decoded.replace('\\','/').replaceAll(";[^/]*","").split("/+")){
                if(segment.isEmpty()||segment.equals("."))continue;
                if(segment.equals("..")){if(!segments.isEmpty())segments.removeLast();}
                else segments.addLast(segment);
            }
            return CANDIDATE.matcher("/"+String.join("/",segments)).matches();
        }catch(IllegalArgumentException ex){return false;}
    }
    @Override protected boolean shouldNotFilter(HttpServletRequest request){
        return !candidate(rawPath(request))&&!candidate(request.getServletPath()+(request.getPathInfo()==null?"":request.getPathInfo()));
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException{
        response.setHeader("Cache-Control","no-store");
        String path=rawPath(request);
        boolean post="POST".equals(request.getMethod()),get="GET".equals(request.getMethod());
        if(path==null||!CANONICAL.matcher(path).matches()||request.getQueryString()!=null||!post&&!get||
            post&&(!CANONICAL_POST.matcher(path).matches()||!LighthouseUploadBody.supportedMedia(request))||
            get&&(!LighthouseUploadBody.validFraming(request)||request.getContentLengthLong()>0||request.getHeader("Transfer-Encoding")!=null||
                request.getHeader("Content-Encoding")!=null||
                request.getContentType()!=null&&!LighthouseUploadBody.supportedMedia(request))){
            response.setStatus(400);response.setContentType("application/problem+json");response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Bad Request\",\"status\":400,\"detail\":\"Malformed or unsupported Lighthouse upload request\",\"code\":\"INVALID_LIGHTHOUSE_UPLOAD\"}");
            return;
        }
        chain.doFilter(request,response);
    }
    /** Second exact-route check at controller entry, without reading any body or parameter. */
    static void requireCanonicalPost(HttpServletRequest request,UUID project,String endpoint){
        String expected="/api/v1/projects/"+project+"/"+endpoint;
        if(!"POST".equals(request.getMethod())||!expected.equals(rawPath(request))||request.getQueryString()!=null||
            !LighthouseUploadBody.supportedMedia(request))throw LighthouseUploadBody.invalid();
    }
}
