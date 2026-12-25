package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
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

/** CANONRY_TRAFFIC_EVENTS owner upload only: reject form/multipart and header-framing aliases before CSRF or multipart parsing can read them. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
final class CanonryTrafficEventsUploadFilter extends OncePerRequestFilter {
    private static final ObjectMapper ERRORS=new ObjectMapper();
    static final String PREVIEWS="canonry-traffic-events-import-previews", IMPORTS="canonry-traffic-events-imports";
    private static final String UUID_RE="[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String FAMILY="(?:"+PREVIEWS+"|"+IMPORTS+")";
    private static final Pattern CANDIDATE=Pattern.compile("/api/v1/projects/[^/]+/"+FAMILY+"(?:/.*)?");
    private static final Pattern CANONICAL=Pattern.compile("/api/v1/projects/"+UUID_RE+"/"+FAMILY+"(?:/"+UUID_RE+")?");
    private static final Pattern CANONICAL_POST=Pattern.compile("/api/v1/projects/"+UUID_RE+"/"+FAMILY);
    private static final Pattern CANONICAL_GET=Pattern.compile("/api/v1/projects/"+UUID_RE+"/(?:"+PREVIEWS+"/"+UUID_RE+"|"+IMPORTS+"(?:/"+UUID_RE+")?)");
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
            post&&!CANONICAL_POST.matcher(path).matches()||get&&!CANONICAL_GET.matcher(path).matches()){
            reject(response,CanonryTrafficEventsUploadBody.invalid());return;
        }
        if(!CanonryTrafficEventsUploadBody.validFraming(request)||
            !((post&&path.endsWith("/"+IMPORTS))||request.getHeader("Idempotency-Key")==null)||
            get&&request.getContentLengthLong()>0){
            reject(response,CanonryTrafficEventsUploadBody.headers());return;
        }
        if((post||request.getContentType()!=null)&&!CanonryTrafficEventsUploadBody.supportedMedia(request)){
            reject(response,CanonryTrafficEventsUploadBody.media());return;
        }
        if(post&&request.getContentLengthLong()>cap(path)){
            reject(response,CanonryTrafficEventsUploadBody.tooLarge());return;
        }
        chain.doFilter(request,response);
    }
    private static int cap(String path){return path.endsWith("/"+PREVIEWS)?CanonryTrafficEventsUploadBody.MAX_REQUEST_BYTES:CanonryTrafficEventsUploadBody.MAX_CONFIRM_BYTES;}
    private static void reject(HttpServletResponse response,CanonryTrafficEventsProblem problem)throws IOException{
        response.setStatus(problem.status());response.setContentType("application/problem+json");response.setCharacterEncoding("UTF-8");
        // Use the writer, never include the original request in the problem object.
        response.getWriter().write(ERRORS.writeValueAsString(problem.dto()));
    }
    /** Second exact-route check at controller entry, without reading any body or parameter. */
    static void requireCanonicalPost(HttpServletRequest request,UUID project,String endpoint){
        String expected="/api/v1/projects/"+project+"/"+endpoint;
        if(!"POST".equals(request.getMethod())||!expected.equals(rawPath(request))||request.getQueryString()!=null)throw CanonryTrafficEventsUploadBody.invalid();
        if(!CanonryTrafficEventsUploadBody.validFraming(request)||(!endpoint.equals(IMPORTS)&&request.getHeader("Idempotency-Key")!=null))throw CanonryTrafficEventsUploadBody.headers();
        if(!CanonryTrafficEventsUploadBody.supportedMedia(request))throw CanonryTrafficEventsUploadBody.media();
        if(request.getContentLengthLong()>cap(expected))throw CanonryTrafficEventsUploadBody.tooLarge();
    }
    static void requireCanonicalGet(HttpServletRequest request,UUID project,String endpoint,UUID resource){
        String expected="/api/v1/projects/"+project+"/"+endpoint+(resource==null?"":"/"+resource);
        if(!"GET".equals(request.getMethod())||!expected.equals(rawPath(request))||request.getQueryString()!=null||!CANONICAL_GET.matcher(expected).matches())
            throw CanonryTrafficEventsUploadBody.invalid();
        if(!CanonryTrafficEventsUploadBody.validFraming(request)||request.getContentLengthLong()>0||request.getHeader("Idempotency-Key")!=null)
            throw CanonryTrafficEventsUploadBody.headers();
        if(request.getContentType()!=null&&!CanonryTrafficEventsUploadBody.supportedMedia(request))throw CanonryTrafficEventsUploadBody.media();
    }
}
