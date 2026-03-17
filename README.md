# JavaParser CLI

A static analysis tool that parses a Spring Boot project's source code and produces a structured `backend-metadata.json` describing its entities, DTOs, controllers, services, and repositories — without requiring compilation or a running application.

## Requirements

- Java 17+
- Maven (or use the included `./mvnw` wrapper)

## Build

```bash
./mvnw clean package
```

## Usage

### CLI mode

Analyzes the target source root and writes `backend-metadata.json` to the current directory. No web server is started.

```bash
java -jar target/javaparser-cli-0.0.1-SNAPSHOT.jar /path/to/backend/src/main/java
```

### API mode

Starts a web server on port `9095`. Send the source root path as a plain-text request body.

```bash
./mvnw spring-boot:run
```

```
POST http://localhost:9095/api/codeparser/analyze
Content-Type: text/plain

/path/to/backend/src/main/java
```

## Output

Both modes produce the same JSON structure:

```json
{
  "entities": [
    {
      "class_name": "Product",
      "table_name": "products",
      "file_path": "com/example/entity/Product.java",
      "fields": [
        { "name": "id", "type": "Long", "column_name": "id", "annotations": ["@Id", "@GeneratedValue"] },
        { "name": "name", "type": "String", "column_name": "product_name", "annotations": ["@Column"] }
      ],
      "relationships": [
        { "type": "ManyToOne", "target_entity": "Category", "field_name": "category", "annotations": ["@ManyToOne"] }
      ]
    }
  ],
  "dtos": [
    {
      "class_name": "ProductRequest",
      "file_path": "com/example/dto/ProductRequest.java",
      "fields": [ ... ]
    }
  ],
  "controllers": [
    {
      "class_name": "ProductController",
      "file_path": "com/example/controller/ProductController.java",
      "base_path": "/api/products",
      "endpoints": [
        {
          "http_method": "POST",
          "path": "/api/products",
          "method_name": "create",
          "call_graph": "ProductController:create->ProductService:save->ProductRepository:save",
          "entity_class": "com.example.entity.Product"
        }
      ]
    }
  ],
  "services": [
    {
      "class_name": "ProductService",
      "file_path": "com/example/service/ProductService.java",
      "methods": ["save", "findAll", "findById", "delete"]
    }
  ],
  "repositories": [
    {
      "class_name": "ProductRepository",
      "file_path": "com/example/repository/ProductRepository.java",
      "entity_class": "Product"
    }
  ]
}
```

**Notes on the output:**
- `file_path` is relative to the source root passed as input, using forward slashes
- `dtos` are detected by class name convention: names ending in `DTO`, `Dto`, `Request`, or `Response`
- `call_graph` traces Controller → Service → Repository up to 5 levels deep
- `table_name` defaults to the lowercase class name if no `@Table(name=...)` is present

## How It Works

JavaParser CLI uses [JavaParser](https://javaparser.org/) with symbol resolution to build an AST of the target project without compiling it. It then runs five extraction passes:

| Section | Detection |
|---|---|
| `entities` | `@Entity` annotation |
| `dtos` | Class name ends with `DTO`, `Dto`, `Request`, `Response` |
| `controllers` | `@RestController` or `@Controller` |
| `services` | `@Service` |
| `repositories` | `@Repository` or extends `*Repository` |