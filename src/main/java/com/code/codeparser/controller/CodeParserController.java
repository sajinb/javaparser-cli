package com.code.codeparser.controller;

import com.code.codeparser.service.CodeParserService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Path;

@RestController
@RequestMapping("/api/codeparser")
public class CodeParserController {

    @Autowired
    private CodeParserService codeParserService;

    @Autowired
    private ObjectMapper mapper;

    @PostMapping(value = "/analyze", produces = MediaType.APPLICATION_JSON_VALUE)
    public JsonNode analyze(@RequestBody String path) throws IOException {
        String jsonString = codeParserService.analyze(Path.of(path));
        return mapper.readTree(jsonString);
    }
}

