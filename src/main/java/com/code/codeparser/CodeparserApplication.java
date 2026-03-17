package com.code.codeparser;

import com.code.codeparser.service.CodeParserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.WebApplicationType;

import java.nio.file.Files;
import java.nio.file.Path;

@SpringBootApplication
public class CodeparserApplication implements ApplicationRunner {

    @Autowired
    private CodeParserService codeParserService;

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(CodeparserApplication.class);
        if (args.length > 0) {
            app.setWebApplicationType(WebApplicationType.NONE);
        }
        app.run(args);
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (args.getNonOptionArgs().isEmpty()) return;

        Path sourcePath = Path.of(args.getNonOptionArgs().get(0));
        if (!Files.isDirectory(sourcePath)) {
            System.err.println("Error: not a valid directory: " + sourcePath);
            System.exit(1);
        }

        String json = codeParserService.analyze(sourcePath);
        Path output = Path.of("backend-metadata.json");
        Files.writeString(output, json);
        System.out.println("Analysis complete → " + output.toAbsolutePath());
    }
}