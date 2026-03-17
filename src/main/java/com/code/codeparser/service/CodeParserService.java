package com.code.codeparser.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import com.github.javaparser.utils.SourceRoot;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class CodeParserService {

    private static final ObjectMapper mapper = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private static final Set<String> RELATIONSHIP_ANNOTATIONS =
            Set.of("OneToOne", "OneToMany", "ManyToOne", "ManyToMany");

    public String analyze(Path rootPath) throws IOException {
        CombinedTypeSolver combinedSolver = new CombinedTypeSolver();
        combinedSolver.add(new ReflectionTypeSolver());
        combinedSolver.add(new JavaParserTypeSolver(rootPath));

        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(combinedSolver));

        SourceRoot sourceRoot = new SourceRoot(rootPath, config);
        List<CompilationUnit> cus = sourceRoot.tryToParse().stream()
                .map(result -> result.getResult().orElse(null))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("entities", extractEntities(cus, rootPath));
        metadata.put("dtos", extractDtos(cus, rootPath));
        metadata.put("controllers", extractControllers(cus, rootPath));
        metadata.put("services", extractServices(cus, rootPath));
        metadata.put("repositories", extractRepositories(cus, rootPath));

        return mapper.writeValueAsString(metadata);
    }

    // -------------------------------------------------------------------------
    // Entity extraction
    // -------------------------------------------------------------------------

    private static List<Map<String, Object>> extractEntities(List<CompilationUnit> cus, Path rootPath) {
        List<Map<String, Object>> entities = new ArrayList<>();
        for (CompilationUnit cu : cus) {
            cu.findAll(ClassOrInterfaceDeclaration.class).forEach(clazz -> {
                if (clazz.isAnnotationPresent("Entity")) {
                    entities.add(buildEntityMetadata(clazz, cu, rootPath));
                }
            });
        }
        return entities;
    }

    private static Map<String, Object> buildEntityMetadata(ClassOrInterfaceDeclaration clazz, CompilationUnit cu, Path rootPath) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("class_name", clazz.getNameAsString());
        entity.put("table_name", extractTableName(clazz));
        cu.getStorage().ifPresent(s -> entity.put("file_path", toRelativePath(rootPath, s.getPath())));

        List<Map<String, Object>> fields = new ArrayList<>();
        List<Map<String, Object>> relationships = new ArrayList<>();

        clazz.getFields().forEach(field -> {
            String relType = getRelationshipType(field);
            if (relType != null) {
                relationships.add(buildRelationshipMetadata(field, relType));
            } else {
                field.getVariables().forEach(var -> fields.add(buildFieldMetadata(var, field)));
            }
        });

        entity.put("fields", fields);
        entity.put("relationships", relationships);
        return entity;
    }

    private static String extractTableName(ClassOrInterfaceDeclaration clazz) {
        String[] name = {clazz.getNameAsString().toLowerCase()};
        clazz.getAnnotationByName("Table").ifPresent(ann -> {
            if (ann instanceof NormalAnnotationExpr) {
                ((NormalAnnotationExpr) ann).getPairs().stream()
                        .filter(p -> p.getNameAsString().equals("name"))
                        .findFirst()
                        .ifPresent(p -> {
                            if (p.getValue().isStringLiteralExpr())
                                name[0] = p.getValue().asStringLiteralExpr().getValue();
                        });
            }
        });
        return name[0];
    }

    private static String getRelationshipType(FieldDeclaration field) {
        return RELATIONSHIP_ANNOTATIONS.stream()
                .filter(field::isAnnotationPresent)
                .findFirst()
                .orElse(null);
    }

    private static Map<String, Object> buildFieldMetadata(VariableDeclarator var, FieldDeclaration field) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("name", var.getNameAsString());
        meta.put("type", field.getCommonType().asString());

        String[] columnName = {var.getNameAsString()};
        field.getAnnotationByName("Column").ifPresent(ann -> {
            if (ann instanceof NormalAnnotationExpr) {
                ((NormalAnnotationExpr) ann).getPairs().stream()
                        .filter(p -> p.getNameAsString().equals("name"))
                        .findFirst()
                        .ifPresent(p -> {
                            if (p.getValue().isStringLiteralExpr())
                                columnName[0] = p.getValue().asStringLiteralExpr().getValue();
                        });
            }
        });
        meta.put("column_name", columnName[0]);

        List<String> annotations = field.getAnnotations().stream()
                .map(a -> "@" + a.getNameAsString())
                .collect(Collectors.toList());
        meta.put("annotations", annotations);

        return meta;
    }

    private static Map<String, Object> buildRelationshipMetadata(FieldDeclaration field, String relType) {
        Map<String, Object> rel = new LinkedHashMap<>();
        rel.put("type", relType);

        String targetEntity = field.getCommonType().asString();
        if (targetEntity.contains("<") && targetEntity.contains(">")) {
            targetEntity = targetEntity.substring(targetEntity.indexOf('<') + 1, targetEntity.lastIndexOf('>'));
        }
        rel.put("target_entity", targetEntity);

        field.getVariables().stream().findFirst()
                .ifPresent(v -> rel.put("field_name", v.getNameAsString()));

        rel.put("annotations", field.getAnnotations().stream()
                .map(a -> "@" + a.getNameAsString())
                .collect(Collectors.toList()));

        return rel;
    }

    // -------------------------------------------------------------------------
    // DTO extraction (convention-based: name ends with DTO/Dto/Request/Response)
    // -------------------------------------------------------------------------

    private static List<Map<String, Object>> extractDtos(List<CompilationUnit> cus, Path rootPath) {
        List<Map<String, Object>> dtos = new ArrayList<>();
        for (CompilationUnit cu : cus) {
            cu.findAll(ClassOrInterfaceDeclaration.class).forEach(clazz -> {
                String name = clazz.getNameAsString();
                boolean isDto = (name.endsWith("DTO") || name.endsWith("Dto")
                        || name.endsWith("Request") || name.endsWith("Response"))
                        && !clazz.isAnnotationPresent("Entity");
                if (isDto) {
                    Map<String, Object> dto = new LinkedHashMap<>();
                    dto.put("class_name", name);
                    cu.getStorage().ifPresent(s -> dto.put("file_path", toRelativePath(rootPath, s.getPath())));

                    List<Map<String, Object>> fields = new ArrayList<>();
                    clazz.getFields().forEach(field ->
                            field.getVariables().forEach(var -> fields.add(buildFieldMetadata(var, field))));
                    dto.put("fields", fields);
                    dtos.add(dto);
                }
            });
        }
        return dtos;
    }

    // -------------------------------------------------------------------------
    // Controller extraction
    // -------------------------------------------------------------------------

    private static List<Map<String, Object>> extractControllers(List<CompilationUnit> cus, Path rootPath) {
        List<Map<String, Object>> controllers = new ArrayList<>();
        for (CompilationUnit cu : cus) {
            cu.findAll(ClassOrInterfaceDeclaration.class).forEach(clazz -> {
                if (clazz.isAnnotationPresent("RestController") || clazz.isAnnotationPresent("Controller")) {
                    Map<String, Object> ctrl = new LinkedHashMap<>();
                    ctrl.put("class_name", clazz.getNameAsString());
                    cu.getStorage().ifPresent(s -> ctrl.put("file_path", toRelativePath(rootPath, s.getPath())));

                    String basePath = getRequestMappingPath(clazz);
                    ctrl.put("base_path", basePath);

                    List<Map<String, Object>> endpoints = new ArrayList<>();
                    clazz.getMethods().forEach(method -> {
                        String httpMethod = getHttpMethod(method);
                        if (httpMethod != null) {
                            Map<String, Object> ep = new LinkedHashMap<>();
                            ep.put("http_method", httpMethod);
                            ep.put("path", (basePath + getRequestMappingPath(method)).replace("//", "/"));
                            ep.put("method_name", method.getNameAsString());

                            CallGraphResult graph = new CallGraphResult();
                            analyzeMethodChain(clazz.getNameAsString(), method, graph, cus, 0);
                            ep.put("call_graph", graph.callChain.toString());
                            if (graph.entityClassName != null) {
                                ep.put("entity_class", graph.entityClassName);
                            }
                            endpoints.add(ep);
                        }
                    });
                    ctrl.put("endpoints", endpoints);
                    controllers.add(ctrl);
                }
            });
        }
        return controllers;
    }

    // -------------------------------------------------------------------------
    // Service extraction
    // -------------------------------------------------------------------------

    private static List<Map<String, Object>> extractServices(List<CompilationUnit> cus, Path rootPath) {
        List<Map<String, Object>> services = new ArrayList<>();
        for (CompilationUnit cu : cus) {
            cu.findAll(ClassOrInterfaceDeclaration.class).forEach(clazz -> {
                if (clazz.isAnnotationPresent("Service")) {
                    Map<String, Object> svc = new LinkedHashMap<>();
                    svc.put("class_name", clazz.getNameAsString());
                    cu.getStorage().ifPresent(s -> svc.put("file_path", toRelativePath(rootPath, s.getPath())));
                    svc.put("methods", clazz.getMethods().stream()
                            .map(MethodDeclaration::getNameAsString)
                            .collect(Collectors.toList()));
                    services.add(svc);
                }
            });
        }
        return services;
    }

    // -------------------------------------------------------------------------
    // Repository extraction
    // -------------------------------------------------------------------------

    private static List<Map<String, Object>> extractRepositories(List<CompilationUnit> cus, Path rootPath) {
        List<Map<String, Object>> repos = new ArrayList<>();
        for (CompilationUnit cu : cus) {
            cu.findAll(ClassOrInterfaceDeclaration.class).forEach(clazz -> {
                boolean isRepo = clazz.isAnnotationPresent("Repository") ||
                        clazz.getExtendedTypes().stream()
                                .anyMatch(t -> t.getNameAsString().contains("Repository"));
                if (isRepo) {
                    Map<String, Object> repo = new LinkedHashMap<>();
                    repo.put("class_name", clazz.getNameAsString());
                    cu.getStorage().ifPresent(s -> repo.put("file_path", toRelativePath(rootPath, s.getPath())));

                    clazz.getExtendedTypes().stream()
                            .filter(t -> t.getNameAsString().contains("Repository")
                                    && t.getTypeArguments().isPresent())
                            .findFirst()
                            .ifPresent(t -> {
                                NodeList<com.github.javaparser.ast.type.Type> args = t.getTypeArguments().get();
                                if (!args.isEmpty()) repo.put("entity_class", args.get(0).asString());
                            });

                    repos.add(repo);
                }
            });
        }
        return repos;
    }

    // -------------------------------------------------------------------------
    // Call-graph tracing (used by controller endpoint extraction)
    // -------------------------------------------------------------------------

    static class CallGraphResult {
        StringBuilder callChain = new StringBuilder();
        String entityClassName;
        boolean repoFound = false;
    }

    private static void analyzeMethodChain(String className, MethodDeclaration method,
                                           CallGraphResult result, List<CompilationUnit> allCus, int depth) {
        if (depth > 5 || result.repoFound) return;

        if (result.callChain.length() > 0) result.callChain.append("->");
        result.callChain.append(className).append(":").append(method.getNameAsString());

        ClassOrInterfaceDeclaration contextClass = method.getParentNode()
                .filter(n -> n instanceof ClassOrInterfaceDeclaration)
                .map(n -> (ClassOrInterfaceDeclaration) n)
                .orElse(null);
        if (contextClass == null) return;

        method.findAll(MethodCallExpr.class).forEach(call -> {
            if (result.repoFound) return;
            call.getScope().filter(Expression::isNameExpr).ifPresent(scope -> {
                String varName = scope.asNameExpr().getNameAsString();
                String varType = getVariableType(varName, method, contextClass);
                if (varType == null) return;

                if (varType.contains("Repository") || varType.contains("Repo")) {
                    result.callChain.append("->").append(getSimpleClassName(varType))
                            .append(":").append(call.getNameAsString());
                    result.repoFound = true;
                    resolveEntityFromRepo(varType, result, allCus);
                } else if (varType.contains("Service") || varType.contains("Manager")) {
                    Optional<MethodDeclaration> impl = findMethodImpl(varType, call.getNameAsString(), allCus);
                    if (impl.isPresent()) {
                        analyzeMethodChain(getSimpleClassName(varType), impl.get(), result, allCus, depth + 1);
                    } else {
                        result.callChain.append("->").append(getSimpleClassName(varType))
                                .append(":").append(call.getNameAsString());
                    }
                }
            });
        });
    }

    private static String getVariableType(String varName, MethodDeclaration method,
                                          ClassOrInterfaceDeclaration contextClass) {
        return method.getParameters().stream()
                .filter(p -> p.getNameAsString().equals(varName))
                .findFirst()
                .map(p -> p.getType().asString())
                .or(() -> method.findAll(VariableDeclarator.class).stream()
                        .filter(v -> v.getNameAsString().equals(varName))
                        .findFirst()
                        .map(v -> v.getType().asString()))
                .or(() -> contextClass.getFields().stream()
                        .filter(f -> f.getVariables().stream().anyMatch(v -> v.getNameAsString().equals(varName)))
                        .findFirst()
                        .map(f -> f.getCommonType().asString()))
                .orElse(null);
    }

    private static void resolveEntityFromRepo(String repoClassName, CallGraphResult result,
                                              List<CompilationUnit> allCus) {
        findClassByName(allCus, getSimpleClassName(repoClassName)).ifPresent(repoInterface ->
                repoInterface.getExtendedTypes().forEach(ext -> {
                    if (ext.getNameAsString().contains("Repository") && ext.getTypeArguments().isPresent()) {
                        NodeList<com.github.javaparser.ast.type.Type> args = ext.getTypeArguments().get();
                        if (args.isEmpty()) return;
                        String entitySimpleName = args.get(0).asString();
                        findClassByName(allCus, entitySimpleName).ifPresentOrElse(
                                entityClass -> {
                                    String pkg = entityClass.findCompilationUnit()
                                            .flatMap(CompilationUnit::getPackageDeclaration)
                                            .map(p -> p.getNameAsString()).orElse("");
                                    result.entityClassName = pkg.isEmpty()
                                            ? entitySimpleName : pkg + "." + entitySimpleName;
                                },
                                () -> result.entityClassName = entitySimpleName
                        );
                    }
                })
        );
    }

    // -------------------------------------------------------------------------
    // Utilities
    // -------------------------------------------------------------------------

    private static Optional<MethodDeclaration> findMethodImpl(String interfaceName, String methodName,
                                                              List<CompilationUnit> allCus) {
        String simpleName = getSimpleClassName(interfaceName);
        Optional<ClassOrInterfaceDeclaration> implClass = findClassByName(allCus, simpleName + "Impl");
        if (implClass.isEmpty()) {
            implClass = allCus.stream()
                    .flatMap(cu -> cu.findAll(ClassOrInterfaceDeclaration.class).stream())
                    .filter(c -> c.getImplementedTypes().stream()
                            .anyMatch(t -> t.getNameAsString().equals(simpleName)))
                    .findFirst();
        }
        return implClass.flatMap(c -> c.getMethodsByName(methodName).stream().findFirst());
    }

    private static Optional<ClassOrInterfaceDeclaration> findClassByName(List<CompilationUnit> cus, String simpleName) {
        return cus.stream()
                .flatMap(cu -> cu.findAll(ClassOrInterfaceDeclaration.class).stream())
                .filter(c -> c.getNameAsString().equals(simpleName))
                .findFirst();
    }

    private static String getSimpleClassName(String qualifiedName) {
        int dot = qualifiedName.lastIndexOf('.');
        return dot == -1 ? qualifiedName : qualifiedName.substring(dot + 1);
    }

    private static String toRelativePath(Path root, Path absolute) {
        return root.relativize(absolute).toString().replace("\\", "/");
    }

    private static String getRequestMappingPath(ClassOrInterfaceDeclaration type) {
        return extractPathFromAnnotation(type.getAnnotationByName("RequestMapping"));
    }

    private static String getRequestMappingPath(MethodDeclaration method) {
        for (String ann : List.of("RequestMapping", "GetMapping", "PostMapping", "PutMapping", "DeleteMapping")) {
            String path = extractPathFromAnnotation(method.getAnnotationByName(ann));
            if (!path.isEmpty()) return path;
        }
        return "";
    }

    private static String getHttpMethod(MethodDeclaration method) {
        if (method.isAnnotationPresent("GetMapping")) return "GET";
        if (method.isAnnotationPresent("PostMapping")) return "POST";
        if (method.isAnnotationPresent("PutMapping")) return "PUT";
        if (method.isAnnotationPresent("DeleteMapping")) return "DELETE";
        return null;
    }

    private static String extractPathFromAnnotation(Optional<AnnotationExpr> annotation) {
        if (annotation.isEmpty()) return "";
        AnnotationExpr expr = annotation.get();
        if (expr instanceof SingleMemberAnnotationExpr single) {
            return single.getMemberValue().asStringLiteralExpr().getValue();
        }
        if (expr instanceof NormalAnnotationExpr normal) {
            return normal.getPairs().stream()
                    .filter(p -> p.getNameAsString().equals("value") || p.getNameAsString().equals("path"))
                    .findFirst()
                    .filter(p -> p.getValue().isStringLiteralExpr())
                    .map(p -> p.getValue().asStringLiteralExpr().getValue())
                    .orElse("");
        }
        return "";
    }
}