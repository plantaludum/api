# Modulith

A foundational project for any technology venture

## What is it?

A kotlin-based Spring Boot application. 
The project uses a hexagonal architecture, along with 
[DDD](https://en.wikipedia.org/wiki/Domain-driven_design) 
principals to create a clean design that helps enforce good programming practice.

Modulith is essentially a microservice architecture designed and intended to be deployed as a monolith. 
There is an operational complexity that comes with a microservices architecture. One can argue that
microservices are a solution to a people problem, rather than something that arose due to an inherent
technical problem. Put simply, there is a point at which the number of people working in a monolith
becomes unwieldy.

**This project is intended for smaller teams that don't want to take on the operational complexities
that come with microservices, but do want to benefit from the microservice advantages.**

One of the primary benefits of microservices is that
it forces an organization to think deeply about the business domain, and how to split it. In the parlance
of DDD, each microservice typically contains a single Bounded Context which addresses a specific 
area of concern for the business. 

Microservices contain various mechanisms to communicate with each other. In order to allow for this, 
patterns have emerged. In essence, each microservice
defines a contract for how other services can speak to it.

In Modulith, we've created an architecture that simulates the communication by contract that separates, 
but relates each separate microservice (or Bounded Context). Every Bounded Context is packaged in its own
maven artifact. This gives us compile time isolation, but we can go further. At runtime, each Bounded Context
runs in its own Spring Application Context. 

What this does is to give us an application architecture that attempts to combine the best of both
monolithic and microservice architectures.

## Testing

Run all commands from the repository root.

### What is covered

The test suite currently includes:

* Architecture tests for bounded-context isolation and package rules via ArchUnit
* Unit tests for security and workflow support code
* Full `server` integration tests that start the application and exercise HTTP endpoints
* PostgreSQL-backed integration tests in `server` using Testcontainers, with the Liquibase changelogs applied to the container by the tests

### Prerequisites

Before running the full suite, make sure:

* Java 21 is installed and active
* Maven is installed
* Docker Desktop or another Docker Engine is running
* The active Docker context is healthy (`docker context show`, `docker info`)

The `server` integration tests start PostgreSQL with Testcontainers (`postgres:17-alpine`, same major version as `dev/docker-compose.yaml`). The first run may take longer because Docker images such as `postgres` and `testcontainers/ryuk` may need to be pulled locally. The schema is not created by Spring Boot: the tests run the Liquibase master changelog against the container themselves (see `docs/liquibase-notes.md`). For what Testcontainers is, how a new test wires it, and the usual pitfalls, see `docs/testcontainers.md`.

### Run the full test suite

```bash
mvn test
```

This is the canonical command for validating the whole project. It builds every module and runs:

* ArchUnit tests in bounded-context modules
* Unit tests across the codebase
* `server` integration tests with Testcontainers

### Run only the server test suite

```bash
mvn -pl server -am test
```

Use `-am` (`--also-make`) when testing `server` in isolation. The `server` module depends on other local modules in the reactor, so `mvn -pl server test` is not the right command for a clean verification.

### Run a focused test class

```bash
mvn -pl server -am -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=org.plantaludum.base.web.integration.taxon.TaxonTest test
```

This is useful when iterating on a single integration test or reproducing a failure quickly.

### Typical verification flow

For a normal change, the recommended progression is:

1. Run a focused test class if you are changing one area.
2. Run `mvn -pl server -am test` if your change touches the HTTP layer, security, wiring, or persistence integration.
3. Run `mvn test` before considering the work complete.

### Troubleshooting

If `server` tests fail during container startup:

* Verify Docker is running: `docker info`
* Verify the active context: `docker context show`
* Re-run the test after Docker is healthy

If the full suite passes except for `server`, treat that as an integration-environment problem first, not necessarily a domain or module-boundary problem.

If tests fail with `NoClassDefFoundError` on a class that obviously exists (for example a
`common` type), or a module suddenly runs far fewer tests than usual, check whether an IDE
language server is building the same workspace concurrently: an Eclipse JDT language server
(m2e import) can rewrite `target/classes` without the Kotlin classes while Maven runs. Run the gate from a copy outside the watched workspace, e.g.
`rsync -a --exclude target/ --exclude .git/ api/ /tmp/api-gate/ && cd /tmp/api-gate && mvn clean test`,
or with `-Dkotlin.compiler.incremental=false -Dkotlin.compiler.daemon=false`.

## Why?

Writing high quality server-side software applications that stand the test of time
is a hard problem. Over time, applications become increasingly complex and suffer from a variety of 
problems, some of which are outlined below.

As illustrated in Figure 1, there are a bevy of concerns, across multiple dimensions that 
software engineers must be mindful of at all times. 

High quality software addresses most, if not all, of these. A good software architecture
will either solve these concerns, make it difficult to violate them, or at the very
least guide the software engineer to produce high quality software.

![Hexagonal Architecture](./docs/software%20product%20quality.png)
(Figure 1)

## Credit Where Credit is due
This application contains influences from a large variety of sources, but there a few sources that are important to 
highlight as their influence played a much larger role.

* [Get Your Hands Dirty on Clean Architecture](https://reflectoring.io/book/) - 
  Each Bounded Context in a modulith application closely follows the packing structured and architectural 
  constraints outlined in this book.
* [Domain Modeling Made Functional](https://fsharpforfunandprofit.com/books/) - 
  Although this book targets F#, the concepts apply to many other modern languages, including Kotlin. 
  This is by far the best book on functional programming and functional domain modeling that I've come across and I
  highly recommend it to everyone. 
* https://github.com/ddd-by-examples/library -
  This application influenced  two big decisions in this project. The first being that each bounded context is
  contained in its own Spring context. The second idea is that persistence operations  are modelled as event handlers.
  More on both of these below.

If I've missed something/someone, contact me. I'm happy to give you credit.

## Some Problems With Traditional Layered Architectures

Traditionally, Spring Boot applications use a layered architecture that looks something like this:

| Spring Boot Application Layers    |
|-----------------------------------|
| Web - Controllers                 |
| Domain - Business Logic           |
| Persistence - Data Access Objects |

Nothing is inherently wrong with this, but a layered architecture has too many 
open flanks that allow bad habits to creep in and make the software increasingly 
harder to modify over time.

Here are just some of the problems that arise:

* **It promotes DB-driven design**
    * By its very definition, the foundation of a conventional layered architecture is the database.
    * This creates a strong coupling between the persistence layer, the domain layer, and often the web layer as well.
    * The persistence code is virtually fused into the domain code, thus it’s hard to change 
      one without the other. That’s the opposite of being flexible and keeping options open.
* **It's prone to shortcuts**
    * The only global rule is that from a certain layer, we can only access components in the same layer or a layer 
below
    * if we need access to a certain component in a layer above ours, we can just push the component down a layer and 
we’re allowed to access it. 
      Problem solved? Over time, the persistence layer will grow fat as we push components down through the layers.
* **It grows hard to test**
    * A common evolution within a layered architecture is that layers are being skipped. We access the persistence 
layer directly from the web layer.
    * We’re implementing domain logic in the web layer, even if it’s only manipulating a single field. 
What if the use case expands in the future?
    * In the tests of our web layer, we not only have to mock away the domain layer, but also the persistence layer.
* **It hides the use cases**
    * In a layered architecture it easily happens that domain logic is scattered throughout the layers.
    * A layered architecture does not impose rules on the “width” of domain services. Over time, this often leads 
to very broad services that serve multiple use cases.
    * A broad service often has MANY dependencies on other Spring beans from the context, at varying layers.
    * A broad service is also often used by many components in the web layer.
    * The end result is ["The Big Ball of Mud"](https://en.wikipedia.org/wiki/Big_ball_of_mud).
* **It makes parallel work difficult**
    * Working on different use cases will cause the same service to be edited in parallel which leads to merge 
conflicts and potentially regressions.

## The Modulith Architecture

The architecture of this project, although still a Spring Boot application, takes a different approach.
None of the individual ideas implemented in this project are new, but the way in which these ideas are combined into
a single architecture is new.

All the following concepts dovetail together in an elegant way, working in concert to provide for a powerful system
architecture. Here is a high level overview of each of the major the design elements of this architecture:

1. [Kotlin](https://kotlinlang.org/docs/home.html)
   - The use of kotlin was a strategic choice. This language provides a number of capabilities not available to Java
   without which this architecture would not be possible.
   - Specifically, the features of kotlin that are heavily leveraged:
     - Coroutines
     - Support for algebraic data types and exhaustive pattern matching
     - Functional Programming support
2. [DDD](https://en.wikipedia.org/wiki/Domain-driven_design)  - Domain Driven Design
   - Not limited to just a set of human procesess for requirements discovery, the output of those
   processes translates directly into the design of the domain of the system
   - In `modulith`, each [Bounded Context](https://martinfowler.com/bliki/BoundedContext.html) is isolated at compile 
   time by packing them in maven artifacts.
   - In addition to this, each Bounded Context is isolated at runtime as well. Each runs in its own Spring Application
   Context.
3. [CQRS](https://martinfowler.com/bliki/CQRS.html) - Command Query Responsibility Segregation
   - Inspired by: https://medium.com/swlh/cqrs-and-application-pipelines-in-kotlin-441d8f7fe427
   - By separating out how Queries (reading data) of the system are performed from the Commands (writing data),
   we can optimize for each independently.
   - This mechanism also provides the mechanism for how a workflow in one Bounded Context can communicate with 
   another Bounded Context.
4. [Hexagonal Architecture](https://alistair.cockburn.us/hexagonal-architecture/)
   - Also knows as a Ports and Adapters architecture
   - An alternative to the 3-layer pancake architecture, this inverts the dependencies so that the domain of the
   application sits at the center, and depends on nothing. 
   - More on this below.
5. [Algebraic Data Types (ADTs)](https://itnext.io/an-introduction-to-algebraic-data-types-9429e49eac27)
    - An alternative to the traditional use of Object Oriented (OO) techniques to model a domain.
    - The gist is that these allow you to move business invariants from runtime checks to the type system, the effect
    of which is to move runtime errors to compile time errors. A huge win.
    - They also inherently provide state machines for each domain in your system
    - These are enabled by kotlin natively, along with exhaustive pattern matching and destructuring
    - These objects are immutable, which lend themselves to
6. [Functional Programming (FP)](https://alvinalexander.com/scala/fp-book/benefits-of-functional-programming/)
    - Follow the link for a brief outline of the benefits
    - This project makes application use cases explicit. Each bounded context exposes typed commands and queries and
   implements them as focused use cases in `application.workflows`.
    - Use cases are implemented with the OSS `workflow` library via `useCase {}` and a thin local support layer in
   `common.usecase`.
    - Use cases do not throw to communicate business failures. Instead, results are returned explicitly as either
   an error or a typed event/output.
    - FP concepts extend beyond just the use case pattern, and are embodied throughout.
7. Asynchronous / Non-Blocking
    - This project makes use of 
   [Kotlin Coroutines](https://kotlinlang.org/docs/coroutines-guide.html).
    - A given server can handle a much higher request volume because requests aren't bound to threads, as they are in
   traditional servers.
    - Coroutine support is weaved throughout such that every operation that's performed, from each web request down
   to each database call are all performed using non-blocking operations.
    - Coroutines are a mechanism that makes parallel programming easy, even fun. In Java, you are forced to use
   primitives (e.g. Thread) that are exceedingly hard to get correct. 
8. Explicit Module Boundaries
   - Each bounded context publishes a typed `*-api` contract that other modules depend on.
   - Cross-context calls happen through those contracts, not through direct imports of another module's implementation.
   - Local in-process communication is implemented via explicit adapters in `adapter.out.module`, making the boundary
   visible and replaceable.
   - The result is an architecture that is easier to reason about today and easier to extract into remote services later.
   
### Hexagonal Architecture to the rescue

![Hexagonal Architecture](./docs/hexagonal-architecture.svg)

### `modulith` bounded context layout

```yml
user: Name of your bounded context (in this case, "user")
  domain: The core. Depends on nothing. All Business Logic. Built using ADTs
  adapter: Adapters connect to outside systems
    in: Input adapters "drive" the system, causing the system to act
      web: Typically Spring Controllers 
    out: Output adapters are "driven" by the system
      module: Local in-process adapters that call other bounded contexts through published `*-api` contracts
      persistence: Typically DB Entity classes and DAOs (e.g. Spring Repositories)
  application: Comprised of Ports and Use Cases, these define the interface to our app.
    workflows: Explicit use cases with defined input/output types
    port: Allows communication between the app core and the adapters
      in: Defines Commands/Events for "driving" operations
      out: Typically interfaces called by the core for "driven" operations
  config: Composition root for the bounded context, including published APIs and local module adapters
```

### How does this layout help build maintainable software?

Name it Clean Architecture, Hexagonal Architecture or Ports and Adapters Architecture - 
by inverting our dependencies so that the domain code has no dependencies to the outside 
we can decouple our domain logic from all those persistence and UI specific problems 
and reduce the number of reasons to change throughout the codebase. And fewer reasons 
to change means better maintainability.

The domain code is free to be modelled as best fits the business problems while 
the persistence and UI code are free to be modelled as best fits the persistence 
and UI problems.

## Guidelines on how to use this project

The architecture closely follows a template outlined in 
[Get Your Hands Dirty on Clean Architecture](https://leanpub.com/get-your-hands-dirty-on-clean-architecture) 
with some notable changes, outlined here

1. **Create a new maven module for any new bounded context**
   
    Out of the box, a `User` bounded context is created for you that includes basic registration 
    and login capability. This module also forms a pattern for any new bounded context.
    
1. **The Domain should be built using Algebraic Data Types**

    More on this below, but for now read these very carefully:

    1. See: https://www.47deg.com/blog/functional-domain-modeling/
    2. See: https://www.47deg.com/blog/functional-domain-modeling-part-2/
    3. See: https://medium.com/rocket-fuel/kotlin-by-class-delegation-favor-composition-over-inheritance-a1b97fecd839
    
1. **Enforce Architecture with ArchUnit**

    This project enforces that the structure of each bounded context strictly enforces the purity
    of the hexagonal architecture through the use of ArchUnit testing. Specifically, it ensures
    that classes cannot import classes from other packages that it **should NOT** have access to.
    
1. **Keep cross-context communication explicit**

    Bounded contexts are allowed to speak to each other only through published `*-api` contracts.
    Local in-process calls belong in `adapter.out.module`, while `config` owns the composition that
    wires those adapters into the running application.

1. **Keep telemetry out of the domain and the application**

    Logs, metrics and traces follow placement rules that the `DependencyRuleTests` of `common`,
    `server` and every implementation module check (`ObservabilityRules` in `common`):

    - `domain` uses no logger and no telemetry library.
    - `application` may log through `structuredLogger`, but imports neither Micrometer nor
      OpenTelemetry. A workflow that must count a business event calls an outgoing port; an
      adapter in `adapter.out` records it.
    - Adapters may use the facade of `common` (`observedJob`, `observabilityContext`) and
      Micrometer. OpenTelemetry classes appear only in `server`, which owns the export.
    - A module API registered with `ModuleApiRegistry.register` is measured without any code in
      the module.

    See [Observability](observability.md) for the conventions and the local stack.
    
## Algebraic Data Types (ADTs) in Modulith

It's always preferable to have compile time issues rather than runtime errors. With the use
of Algebraic Data Types (ADTs) we can do just that. The effect is to move your business invariants
from run-time to compile-time checks. Consider the following.

```java
// Java
class LibraryBook {
    String title;
    CheckoutStatus status; // Available, CheckedOut, Overdue
    Date dueDate;
}

class BookService {
    public LibraryBook checkoutBook(LibraryBook book) {
        if (CheckoutStatus.Available != book.getStatus()) {
            throw Exception();
        }
        book.setStatus(CheckoutStatus.CheckedOut);
        // ...
    }
}
```

Versus

```kotlin
sealed class LibraryBook {
  class AvailableBook(val title: String) : LibraryBook()
  class CheckedOutBook(val title: String, dueDate: Date) : LibraryBook()
}

class BookService {
  fun checkoutBook(book: AvailableBook): CheckedOutBook {
    return CheckedOutBook(book.title, getCheckoutDate())
  }
}
```

In the first example, it's possible you can try to checkout a book in the wrong status.
You can't checkout a book if it's already checkedout.
Furthermore, we could have logic bugs where the returned instance is actually incorrect.

In the second example, that error simply can't happen. By moving the status into the type system,
we can construct APIs that ensure we get books in the correct statuses.
Not only that, but we ensure the return type is also exactly correct.

### Only Relevant Data
In the first example, the `dueDate` property has no meaning if a book is available
and should probably be `null`. Anytime `null` is a possibility, you leave yourself open to 
`NullPointerException`.

In the 2nd example, each type of `LibraryBook` only contains the state relevant for that state.
No null fields at all. No non-relevant fields ever.

### Always Consistent

In `modulith`, domain objects enforce their internal consistency. That is, if you have an instance of a domain type
it is guaranteed it is in a valid state. Here's an example for a simple type:

```kotlin
class NonEmptyString private constructor(override val value: String)
  : SimpleType<String>() {
  companion object {
    fun of(value: String): ValidatedNel<ValidationError, NonEmptyString> = ensure {
      validate(NonEmptyString(value)) {
        validate(NonEmptyString::value).isNotEmpty()
      }
    }
  }
}
```

This domain type is a String that guarantees it is non-null and non-empty. No more 
```java
if (StringUtils.isBlank(string)) {...}
```

You can use this type to build more complex types. As with the other domain ADTs, 
you use the factory method `of()` to create an instance from primitive values.
If the validation succeeds, you have your instance, otherwise you get a list 
of all validation errors. `NonEmptyString` has a single validation, but more complex
types will have multiple validations. The error case will return all validation errors to you, 
not just the first.

There are other types like this one, and you can create your own. Again, these concepts
are a practical implementation of the *prefer compile time to runtime errors*.

## Use Cases

As outlined above, one of the inherent problems of the traditional layered architecture is that use
cases are implicit. If someone were to ask you what use cases your application supports, would you 
be able to tell them? Where are they? What are they?

One possible answer, and one that isn't necessarily incorrect, is that the use cases are derived from
the various API endpoints your application supports. Look at all the REST API endopints (or GraphQL, etc), 
viola, you have your answer.

However, look just beneath the surface of the API and then where's the logic? The logic for each use
case is typically spread out across a variety of services, and even across layers. To answer the question "_What does 
API <fill in the blank> do?_", engineers have to go spelunking into the code, opening a variety of services, 
following call hierarchies, to eventually build a picture to say, "_X, Y, and Z happens_".

`Modulith` solves this by making use cases explicit. Each use case lives in `application.workflows`, accepts
typed input (`Command` or `Query`), and returns an explicit result.

### The Use Case Pattern

A use case is the application-level orchestration for one operation. It contains the "WHAT", not the "HOW":

- validate and translate input
- call domain logic and output ports
- coordinate other bounded contexts through their published APIs
- return a typed result explicitly

This project implements use cases with the OSS `workflow` library and a thin support layer in `common.usecase`.
The important architectural point is not the library itself, but that the use case is explicit, typed, and easy to find.

### How to build a Use Case

The guiding principle is still that a use case contains the orchestration while the implementation details live behind
ports, services, domain objects, or local module adapters.

To wit, say you have a use case for user registration. To satisfy that use case the following must occur:
* Validate the input
* Save a new User Entity to the DB
* Send a welcome email to the new user

The use case would invoke methods to do the above, but the logic to accomplish these steps exists outside
the use case itself, typically in domain types, narrow application services, or adapters behind ports.

### How to create Services

In contrast to how Spring Services are typically built, under this architecture, methods on a service should
be small and single purpose without side effects (to the extent that's possible). This takes inspiration from
functional programming, where in a pure FP application, methods are referentially transparent. That is, given an input
you will always get the same output, with no side effects.

Inside this architecture, you compose a use case by assembling small single purpose service methods. Because service
methods are small and single purpose, they are more easily tested, more easily composed. When you have a new use case
that is similar to an existing one, you create a new use case instance, but combine the service methods in a 
slightly different way.

* Keep your service methods small.
* Keep your service methods of single purpose. It should do one thing.
* A service method name should say what the method does. It should do nothing else.

This helps solve the problems of ever-growing complexity of services. Service methods tend to get more complex over
time. Service dependencies (via injection) tend to grow over time. Service methods tend to get more complex over time.

The explicit use case pattern gives you a place to assemble service methods like Lego blocks to create a full use case,
or just a sub-process.

## Cross-Context Communication

The key baseline architectural choice in this project is that bounded contexts communicate by contract.

Each bounded context:

* publishes a `*-api` module that other modules may depend on
* registers its concrete API implementation inside its own Spring application context
* exposes local in-process adapters in `adapter.out.module` for calling other bounded contexts
* keeps the composition of those adapters in `config`

At runtime, the parent `server` context imports only the web adapters and local module-adapter configurations it needs
to compose the application. The actual bounded-context implementations still live in separate child contexts.

This gives us:

* compile-time module isolation via Maven artifacts
* runtime isolation via separate Spring application contexts
* explicit seams where a local adapter could later be replaced by a remote client

### Example: author names in `quiz` through `UserProfileApi`

The author-name search of quizzes needs data owned by `user` (the `user_profile`
mirror of Keycloak usernames). `quiz` never reads that table: it calls the
read-only `UserProfileApi` published in `user-api` (`getUsernames` for a page,
`findUserIdsByName` for a search term), exactly like friends are resolved through
`FriendshipApi`, and injects the resulting ids into its own SQL
(`author IN (:nameAuthors)`, OR-ed inside its full-text clause). The contract
exposes no write operation; the mirror is maintained inside `user` (JWT path,
Keycloak catch-up, seeders — see `docs/keycloak-profile-sync.md`). An ArchUnit
rule in `quiz` (`quizUsesOnlyTheUserApiContract`) guards the boundary on top of
Maven.

The word tokenization used on both sides lives once in
`common.persistence.FullTextSearch`.

### Example: search previews in `taxon` through `ObservationApi` (008, 009)

`taxon` depends on `observation-api` for the search previews only
(`ObservationMediaAdapter`). Each search card shows one preview image and its status, read through
`ObservationApi.getSearchPreviews`: it answers from the cache, never calls GBIF
during the call, and may queue a background fill owned by `observation`. `taxon`
passes an opaque requester key, so that a user's newest search goes first.
`taxon` reaches the contract through its own port (`TaxonMediaPort`) and the
`ObservationMediaAdapter` in `adapter.out.module`. An ArchUnit rule in `taxon`
(`noDependencyOnObservationImplementation`) forbids any import of the `observation`
implementation.

The search DTOs (`TaxonSearchDtoOut`, `TaxonSearchPageDtoOut`) carry `MediaDtoOut`, so
they live in the `taxon` module, not in `taxon-api`: no other module reads a search,
and `taxon-api` stays free of `observation-api`. The search port (`SearchTaxaPort`) is
internal to `taxon` and is not part of `TaxonApi`. The follow-up read of the pending
previews is a web endpoint of `observation` with its own internal port
(`GetTaxaPreviewsPort`).

### The reader language (009)

`LanguagePreference` lives in `common`, which every module already depends on, so no
module needs a new edge to carry it (`feed` does not depend on `taxon-api`). Only
`adapter.in.web` reads the `Accept-Language` header (an ArchUnit rule in `taxon`,
`quiz` and `feed`); the value then travels in the queries of `taxon-api`, `quiz-api`
and `feed-api`, whose default is English.

### Example: bulk ingestion through `TaxonImportApi` and `ObservationImportApi`

`./ingest` lives in `server`, which composes the modules and owns no data. It drives
the two imports through contracts published in the `*-api` modules, like `./seed`
and `./enrich`:

- `TaxonImportApi` (`taxon-api`): `importColdp` loads the Catalogue of Life
  referential;
- `ObservationImportApi` (`observation-api`): count, request, follow and save a
  GBIF download, then `importDwca`.

The DWCA import needs the species of each occurrence's taxon. `observation` already
depends on `taxon-api` and asks `TaxonApi.resolveObservationTaxa` through its own
port (`TaxonResolutionPort`, adapter `TaxonResolutionAdapter` in
`adapter.out.module`), the same call its other writes make: no new Maven edge. The
staging tables and the `COPY` streams stay inside each module's
`adapter.out.persistence`; the zip reader is the `adapter.out.dwca` adapter of
`observation`, declared in its ArchUnit rules. Neither module reads the other's
tables.

### Example: species descriptions and `taxon-api`

`species-description` stores the description schema and the description of each taxon. It
depends on `common`, on its own contract and on `taxon-api`, and on no other module.

- Its contract module, `species-description-api`, holds only `SpeciesDescriptionImportApi`
  (load a schema file, import a data export), which `./ingest botascopia` drives from `server`
  like the two imports above.
- Its two reads are web endpoints of the module itself. Their port,
  `SpeciesDescriptionReadApi`, stays in the implementation module, as `FeedbackApi` does: no
  other module reads a description.
- A description is attached to a taxon by its id only. The table of values has no foreign key
  to `taxon`, and the module never reads the tables of `taxon`.

It asks `taxon` two questions, through its own port (`TaxonLookupPort`) and the
`TaxonLookupAdapter` in `adapter.out.module`:

- `TaxonApi.getAcceptedTaxaByCanonicalNames`: the accepted taxa of each name of an export, in
  one call for the whole file. A name with no taxon or with several is left to the caller,
  which looks it up in the mapping file of the operator;
- `TaxonApi.getTaxaWithIds`: which ids exist, for the taxon of a read and for the ids of the
  mapping file.

The readers of the schema file and of the export are the `adapter.out.botascopia` adapter,
declared in the ArchUnit rules of the module. `taxon` does not know that descriptions exist:
the edge goes one way.

### Quiz creation enrichment

The quiz JDBC adapter writes the quiz aggregate and its enrichment intention in one local
transaction. The quiz worker calls the observation module through `TaxonObservationsEnrichmentApi` and
acknowledges the outbox only after a durable observation receipt. Neither module queries the
other's tables. `ModuleApiRegistry` stays in config and module adapters.

The durable workers are driven by `adapter.in.scheduling` because the server's ready event and
periodic wakeups initiate incoming application work through ports. The preview scheduler in
`adapter.out.async` remains an outgoing queue used by existing observation workflows. ArchUnit
declares the new incoming package and continues to enforce adapter, workflow and module-registry
boundaries. See [how the enrichment works](taxon-observations-enrichment.md) and its
[activation and reconciliation](enrichment.md#exploitation-de-lenrichissement-à-la-création-dun-quiz).

## Architectural Enforcement

This architecture is only useful if it is hard to violate.

The project now enforces the baseline in three ways:

* Maven module boundaries constrain compile-time dependencies
* ArchUnit tests enforce bounded-context package rules and confine local module-bridge code to approved layers
* a modular-boot smoke test boots the real parent/child/sibling application-context hierarchy and verifies the published APIs are available

## ACL system

This project uses a small ACL library to keep authorization explicit, type-safe, and close to the domain model.
The goal is to make permission checks easy to compose without pushing the codebase back toward stringly, exception-driven
security logic.

At a high level:

* `acl-core` models resources, subjects, roles, and permission evaluation
* `acl-core` now also exposes an authorizer-first API via `Authorizer<S, R>`
* `acl-arrow` adds `Raise`-based helpers for functional workflows
* `acl-spring-security` resolves the current Spring Security subject
* `acl-spring-security-arrow` bridges Spring Security and Arrow for ergonomic workflow/persistence checks

### Core ACL example

```kotlin
val quizAcl = acl("quiz-123") {
  manager("u_owner")
  reader("u_service-advisor")
  anonymousReader()
}

val subject = AccessSubject("u_owner", roles = emptySet())
val allowed = AclChecker().hasPermission(quizAcl, subject, Permission.MANAGE)
```

### Arrow example

```kotlin
either<AuthorizationError, Unit> {
  val checker = AclChecker()
  checker.ensureCanWrite(
    subject = AccessSubject("u_owner", emptySet()),
    acl = quizAcl
  )
}
```

### Authorizer example

```kotlin
val quizAccess = authorizer<AccessSubject, Quiz> {
  canManage { subject, quiz ->
    subject.userId == quiz.userId.value || "ROLE_ADMIN" in subject.roles
  }

  canWrite { subject, quiz ->
    canManage(subject, quiz)
  }

  canRead { subject, quiz ->
    canWrite(subject, quiz)
  }
}
```

### Spring Security example

```kotlin
@Component
class QuizPersistenceAdapter(
  private val accessSubjects: SpringSecurityAccessSubjectProvider,
) {
  context(_: Raise<WorkflowError>)
  suspend fun checkReadAccess(quiz: Quiz) {
    accessSubjects.ensureCurrentUserCanRead(quiz)
  }
}
```

In this project we now use the authorizer-first API as a resource-shaped wrapper around `SecuredResource.acl()`
for domain and persistence objects, while keeping explicit `Acl` checks for the few event DTO and special-case
call sites where that lower-level form is still the clearest fit.
## CQRS
### Commands, Queries, Events

CQRS in this project is intentionally lightweight and type-driven.

* `Command` represents an operation that intends to change state
* `Query` represents an operation that reads state
* typed events/results represent the successful outcome of a use case

This separation matters because:

* it keeps application intent explicit at the type level
* it gives each use case a narrow, discoverable input and output shape
* it provides a clean contract language for communication between bounded contexts through the `*-api` modules

In practice, the pattern looks like:

* controllers and other inbound adapters send a `Command` or `Query`
* an explicit use case in `application.workflows` handles it
* the use case returns either an application error or a typed event/output

The project does not use CQRS as a separate distributed infrastructure or event-sourcing platform. It uses CQRS as a
clarifying application design tool.

## Arch Unit

ArchUnit is part of the architecture, not just a test convenience.

The bounded-context modules contain ArchUnit tests that enforce the package and dependency rules described in this
README. Those rules help ensure that:

* domain code does not depend on adapters or application orchestration
* use cases do not reach into adapter implementations directly
* adapters remain in the correct incoming and outgoing layers
* local module boundary plumbing stays confined to approved places such as `adapter.out.module` and `config`

This project also uses architecture tests to protect the modular runtime composition:

* the `server` composition root is the only place allowed to wire bounded-context implementations together
* the real parent/child/sibling Spring context hierarchy is booted in tests to catch violations that compile-time
  rules alone cannot see

The point is simple: the architecture should be difficult to violate accidentally.

## Running locally

1. Start the local development stack: PostgreSQL on port `5455` and Keycloak on port `8095`. The compose file reads its settings from `dev/.env`, so create it from the example first:
   ```
   cp dev/.env.example dev/.env
   cd dev && docker compose up -d
   ```

   If you only need the database, a single container is enough:
   ```
   docker run -d -p 5455:5432 --name plantaludum-postgres \
     -e POSTGRES_DB=plantaludum -e POSTGRES_USER=plantaludum -e POSTGRES_PASSWORD=password \
     postgres:17
   ```

2. Apply the schema with Liquibase. The connection settings live in `liquibase.properties` (database `plantaludum`, user `plantaludum`, port `5455`):
   ```
   mvn -N liquibase:update
   ```

   Spring Boot does not run Liquibase at startup, so `spring.liquibase.change-log` in `application.yml` is inert; migrations are applied by the Maven plugin or by the tests themselves. See `docs/liquibase-notes.md` for the details.

3. To run in IntelliJ, create a Spring Boot run configuration with the main class: `org.plantaludum.base.server.PlantaludumApplication`
4. Note, you'll need to run on Java 21 to take advantage of the virtual threads.
