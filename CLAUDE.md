# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

See `README.md` for build instructions, usage (CLI and API modes), and the full `backend-metadata.json` output schema.

## Build & Run (quick reference)

```bash
./mvnw clean package
java -jar target/javaparser-cli-0.0.1-SNAPSHOT.jar /path/to/src   # CLI mode
./mvnw spring-boot:run                                              # API mode (port 9095)
```

## Architecture

This is a single-purpose Spring Boot service that performs **static AST analysis** of other Spring Boot projects to produce structured metadata.

**Request flow:**
```
POST /api/codeparser/analyze (CodeParserController)
        ↓
CodeParserService.analyze(Path rootPath)
        ↓
JavaParser AST + Symbol Resolution → backend-metadata.json
```

**`CodeParserService.analyze()` pipeline:**
1. Configures a `CombinedTypeSolver` (JDK reflection + source-level `JavaParserTypeSolver`) for type resolution without compiled bytecode
2. Parses all `.java` files in the target root into JavaParser `CompilationUnit` ASTs
3. Runs five parallel extraction passes over the AST list:
   - **entities** — classes with `@Entity`; splits fields into regular fields (`@Column`) and relationships (`@OneToOne`, `@OneToMany`, `@ManyToOne`, `@ManyToMany`)
   - **dtos** — classes whose name ends with `DTO`, `Dto`, `Request`, or `Response` (and no `@Entity`)
   - **controllers** — classes with `@RestController`/`@Controller`; traces each endpoint's call graph (depth ≤ 5) through Service → Repository layers
   - **services** — classes with `@Service`; lists method names
   - **repositories** — classes extending `*Repository`; extracts the entity type argument

**`CallGraphResult` inner class** accumulates the call chain string and resolved `entityClassName`; `repoFound` stops recursion once a repository is reached.

**Type resolution** uses three strategies in sequence: method parameters → local variable declarations → class field declarations (`@Autowired`).

**`file_path`** in all sections is relative to the `rootPath` passed in the request body, using forward slashes.

## Key Notes

- No tests exist in the project; the `src/test/` directory is empty
- Java 17, Spring Boot 3.5.10, JavaParser 3.25.9