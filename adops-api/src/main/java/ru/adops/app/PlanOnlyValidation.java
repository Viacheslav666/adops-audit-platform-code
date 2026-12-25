package ru.adops.app;

import java.net.URI;
import java.time.ZoneId;
import java.util.Locale;
import java.util.HashSet;
import java.util.List;
import static ru.adops.app.PlanOnlyModels.*;

final class PlanOnlyValidation {
  private PlanOnlyValidation() {}
  static String name(String name) {
    if(name==null || name.isBlank() || name.strip().length()>120) throw PlanOnlyProblem.bad("INVALID_PROJECT","Project name required (max 120 chars)");
    return name.strip();
  }
  static Config config(Config c) {
    if(c==null || c.siteUrl()==null || c.siteUrl().length()>2048 || c.market()==null || !c.market().matches("[A-Z]{2}") ||
       c.language()==null || !c.language().matches("[a-z]{2,3}(-[A-Z]{2})?") ||
       (!"DESKTOP".equals(c.device()) && !"MOBILE".equals(c.device())) || c.timezone()==null ||
       c.maxPages()==null || c.maxPages()<1 || c.maxPages()>10000 || c.maxDepth()==null || c.maxDepth()<0 || c.maxDepth()>20)
      throw PlanOnlyProblem.bad("INVALID_CONFIG","Invalid market, language, device, timezone or crawl limits");
    if(!List.of(Locale.getISOCountries()).contains(c.market()))
      throw PlanOnlyProblem.bad("INVALID_CONFIG","Market must be an ISO 3166-1 alpha-2 code");
    try {
      ZoneId.of(c.timezone());
      if(!ZoneId.getAvailableZoneIds().contains(c.timezone()) && !c.timezone().equals("UTC")) throw new IllegalArgumentException();
      URI u=URI.create(c.siteUrl().strip());
      String host=u.getHost();
      if(host==null || !host.matches("(?i)[a-z0-9-]+(?:\\.[a-z0-9-]+)+") ||
         host.matches("[0-9.]+") || host.toLowerCase(Locale.ROOT).endsWith(".local") ||
         host.toLowerCase(Locale.ROOT).endsWith(".localhost") || host.toLowerCase(Locale.ROOT).endsWith(".internal") ||
         u.getUserInfo()!=null || u.getQuery()!=null || u.getFragment()!=null ||
         !("http".equalsIgnoreCase(u.getScheme()) || "https".equalsIgnoreCase(u.getScheme())) ||
         (u.getPort()!=-1 && u.getPort()!=("http".equalsIgnoreCase(u.getScheme()) ? 80:443))) throw new IllegalArgumentException();
      // Syntax only: NEVER resolves or fetches a host. Domain verification remains out of S1a.
      String normalized=new URI(u.getScheme().toLowerCase(Locale.ROOT),null,host.toLowerCase(Locale.ROOT),-1,
            u.getPath()==null || u.getPath().isEmpty()?"/":u.getPath(),null,null).normalize().toASCIIString();
      return new Config(normalized,c.market(),c.language(),c.device(),c.timezone(),c.maxPages(),c.maxDepth());
    } catch (Exception e) { throw PlanOnlyProblem.bad("INVALID_CONFIG","Invalid public HTTP(S) URL or IANA timezone; no scan is performed"); }
  }
  static List<String> ids(List<String> ids) {
    if(ids==null || ids.isEmpty() || ids.size()>184 || ids.stream().anyMatch(x->x==null||x.isBlank()||x.length()>64) ||
      new HashSet<>(ids).size()!=ids.size()) throw PlanOnlyProblem.bad("INVALID_RULES","Select 1–184 unique known rule IDs");
    return ids.stream().sorted().toList();
  }
  static String key(String key) {
    if(key==null || !key.matches("[!-~]{16,128}")) throw PlanOnlyProblem.bad("INVALID_IDEMPOTENCY_KEY","Idempotency-Key must be 16–128 visible ASCII characters");
    return key;
  }
}
