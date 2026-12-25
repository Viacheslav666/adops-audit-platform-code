package ru.adops.app;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import java.io.IOException;
import java.util.UUID;

/** Enforce explicit staging workspace allowlist even for endpoints whose repository has only membership RLS. */
final class StagingMembershipFilter extends OncePerRequestFilter {
    private final AdopsRuntimeMode mode;private final PlanOnlyService projects;
    StagingMembershipFilter(AdopsRuntimeMode mode,PlanOnlyService projects){this.mode=mode;this.projects=projects;}
    @Override protected boolean shouldNotFilter(HttpServletRequest request){return !request.getRequestURI().substring(request.getContextPath().length()).startsWith("/api/v1/");}
    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)throws ServletException,IOException{
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null||auth instanceof AnonymousAuthenticationToken||!auth.isAuthenticated()){chain.doFilter(req,res);return;}
        if(!(auth.getPrincipal() instanceof StagingSecurityConfig.StagingUser)){res.setStatus(401);return;}
        // Revoke session access when last allowlisted membership disappears; service also checks current role in each transaction.
        try{
            if(projects.workspaces(auth.getName()).items().isEmpty()){
                var session=req.getSession(false);if(session!=null)session.invalidate();
                SecurityContextHolder.clearContext();res.setStatus(401);return;
            }
        }catch(RuntimeException unavailable){res.setStatus(503);return;}
        String value=req.getHeader("X-Workspace-Id");
        if(value!=null&&!value.isBlank())try{UUID id=UUID.fromString(value);if(id.toString().equalsIgnoreCase(value)&&!mode.allows(id)){res.setStatus(404);return;}}
        catch(IllegalArgumentException invalid){/* existing API header validation provides 400 */}
        chain.doFilter(req,res);
    }
}
