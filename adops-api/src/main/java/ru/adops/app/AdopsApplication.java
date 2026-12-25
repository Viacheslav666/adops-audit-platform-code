package ru.adops.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AdopsApplication {
    public static void main(String[] args) {
        if(args.length==1&&args[0].equals("--adops-migrate-only")){
            try{StagingMigration.run();return;}
            catch(Exception failure){throw new IllegalStateException("Staging migrate-only operation failed");}
        }
        SpringApplication.run(AdopsApplication.class,args);
    }
}

