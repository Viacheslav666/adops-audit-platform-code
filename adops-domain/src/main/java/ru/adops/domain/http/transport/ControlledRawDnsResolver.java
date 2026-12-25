package ru.adops.domain.http.transport;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

/**
 * Adapter contract for a controlled raw A+AAAA backend. Not a DNS client; no system resolver
 * or fallback. Backend implementation must authenticate/configure its resolver and preserve
 * raw answer bytes, prove both queries complete (including CNAME chain, truncation handling),
 * forbid search domains, and enforce deadline/response-size/answer/CNAME bounds before allocating.
 */
public final class ControlledRawDnsResolver implements Resolver {
    public enum Type { A, AAAA }
    public record Record(Type type,byte[] address){
        public Record{
            Objects.requireNonNull(type);
            Objects.requireNonNull(address);
            if(address.length!=(type==Type.A?4:16))throw new IllegalArgumentException("Invalid raw record");
            address=address.clone();
        }
        @Override public byte[] address(){return address.clone();}
    }
    public record Answers(String absoluteQuestion,boolean completeA,boolean completeAAAA,List<Record> records) {
        public Answers { Objects.requireNonNull(absoluteQuestion);records=List.copyOf(records); }
    }
    @FunctionalInterface public interface Backend {
        Answers bothTypes(String absoluteQuestion,int timeoutMs,int maxAnswers) throws Unavailable;
    }
    private final Backend backend;
    public ControlledRawDnsResolver(Backend backend){this.backend=Objects.requireNonNull(backend);}

    @Override public List<PublicAddress> resolveAll(String absoluteDnsName,int timeoutMs,int maxAnswers)throws Unavailable{
        try{
            if(absoluteDnsName==null||!absoluteDnsName.endsWith(".")||timeoutMs<1||timeoutMs>10_000||
                maxAnswers<1||maxAnswers>64)throw new Unavailable();
            String host=absoluteDnsName.substring(0,absoluteDnsName.length()-1);
            ApprovedTargets.validateDnsName(host);
            long start=System.nanoTime();
            Answers answers=backend.bothTypes(absoluteDnsName,timeoutMs,maxAnswers);
            if(System.nanoTime()-start>=TimeUnit.MILLISECONDS.toNanos(timeoutMs)||answers==null||
                !absoluteDnsName.equals(answers.absoluteQuestion())||!answers.completeA()||!answers.completeAAAA()||
                answers.records().isEmpty()||answers.records().size()>maxAnswers)throw new Unavailable();
            var raw=new ArrayList<PublicAddress>(answers.records().size());
            for(Record record:answers.records())raw.add(new PublicAddress(record.address()));
            // Reject mixed or forbidden answers even if called independently of guard.
            PublicAddress.choose(raw,maxAnswers);
            return List.copyOf(raw);
        }catch(RuntimeException ex){throw new Unavailable();}
    }
}
