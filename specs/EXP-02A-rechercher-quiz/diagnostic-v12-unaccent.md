# Diagnostic V12 — « pres » ne trouve pas « Les fleurs des prés »

**Date** : 2026-12-02
**Branche** : `feat/exp-02a-rechercher-quiz` (tête `716a278` au moment du diagnostic)
**Verdict** : le code de la branche fonctionne ; l'instance servie sur **8081** exécute un
build périmé et incohérent. Aucun correctif de code n'est nécessaire pour V12.

## 1. État de l'instance 8081 (lecture seule, aucun kill)

```
$ lsof -nP -i tcp:8081
java 96756 admin ... TCP *:8081 (LISTEN)

$ ps -p 96756 -o pid,ppid,lstart,command
96756 96679 Wed Dec  2 07:04:57 2026  java ... -cp .../api/server/target/classes:.../org/plantaludum/quiz/1.0-SNAPSHOT/quiz-1.0-SNAPSHOT.jar:...

$ lsof -a -p 96756 -d cwd
/Users/admin/Documents/lab/personal/plantaludum/api/server
```

Deux faits décisifs :

1. **Le module `quiz` vient de `~/.m2`, pas de la branche.** Le classpath contient
   `~/.m2/repository/org/plantaludum/quiz/1.0-SNAPSHOT/quiz-1.0-SNAPSHOT.jar`, daté du
   **29 novembre 19:41** — avant le correctif d'échappement et avant `unaccent`
   (`strings` sur `QuizPersistenceAdapter.class` : 0 occurrence de `plantaludum_unaccent`).
   C'est exactement le code qui fait `LIKE '%pres%'` sur un titre accentué, donc qui ne peut
   pas trouver « prés » : le symptôme V12 est cohérent avec ce jar.
2. **Le serveur tourne sans sa configuration de sécurité.** Toutes les routes répondent 401,
   y compris celles qui sont `permitAll` dans la branche :

   ```
   GET /api/v1/quizzes/search?name=pres   -> 401
   GET /actuator/health                   -> 401
   Set-Cookie: JSESSIONID=...            (contraire à SessionCreationPolicy.STATELESS)
   WWW-Authenticate: Bearer resource_metadata=...
   ```

   Au moment de l'inspection, `server/target/classes` ne contenait **aucun `.class`** :
   l'instance a démarré sur un build incomplet (cache Kotlin incrémental / `clean`
   concurrent), d'où la chaîne de sécurité par défaut et les 401.

## 2. Ce que dit la base dev

```sql
SELECT id, name FROM quiz
WHERE plantaludum_unaccent(upper(name)) LIKE '%' || plantaludum_unaccent(upper('pres')) || '%';

12628a12-9b9b-3f35-a3cf-5111b513e5b5 | Les fleurs des prés
```

Les migrations consolidées sont appliquées (`pg_trgm`, `unaccent`, wrapper `IMMUTABLE`,
index `plantaludum_unaccent(upper(name))`). La donnée et le schéma sont corrects.

## 3. Le code de la branche, prouvé sur un port scratch (8082)

Instance démarrée avec les `target/classes` des modules de la branche (aucun `install`,
aucune modification de `~/.m2`), base dev :

```
GET /api/v1/quizzes/search?name=pres        -> total=1  ["Les fleurs des prés"]
GET ...?name=fleurs                         -> total=2  ["Les fleurs du jardin", "Les fleurs des prés"]
GET ...?name=fleurs%20des%20pres            -> total=1  ["Les fleurs des prés"]
GET ...?name=FLEURS%20DES%20PR%C3%89S       -> total=1  ["Les fleurs des prés"]
GET ...?name=jardin                         -> total=1  ["Les fleurs du jardin"]
GET ...?name=zzz                            -> total=0
```

Trace JDBC de la requête réellement émise :

```
SELECT id FROM quiz WHERE plantaludum_unaccent(upper(name)) LIKE '%' || plantaludum_unaccent(upper(?)) || '%'
SELECT COUNT(1) FROM "quiz" WHERE "quiz"."id" IN (?) AND ("quiz"."visibility" = ?)
SELECT ... FROM "quiz" WHERE "quiz"."id" IN (?) AND ("quiz"."visibility" = ?) ORDER BY "quiz"."created_at" DESC, "quiz"."id" ASC LIMIT 10
```

## 4. Cause racine

`mvn -pl server spring-boot:run` (utilisé pour l'instance 8081) résout les modules du
réacteur **depuis `~/.m2`**, pas depuis `target/classes`. Sans `mvn install`, le serveur
embarque l'ancien jar `quiz` du 29 novembre. L'instance a en plus démarré sur un
`server/target/classes` incomplet (401 sur les routes publiques).

## 5. Procédure de relance pour l'utilisateur

Depuis `api/` (arrêter d'abord l'instance 8081 — elle appartient à l'utilisateur) :

```bash
# 1. arrêter l'ancienne instance (PID affiché par lsof -nP -i tcp:8081)
kill <pid-java-8081> <pid-maven-8081>

# 2. appliquer les migrations consolidées (jamais au boot)
mvn -N liquibase:update

# 3. publier les modules de la branche dans ~/.m2 (indispensable : spring-boot:run
#    lit les modules depuis le dépôt local, pas depuis le réacteur)
mvn -DskipTests install

# 4. relancer le serveur sur 8081
SERVER_PORT=8081 mvn -pl server spring-boot:run
```

Contrôle :

```bash
curl -s "http://localhost:8081/api/v1/quizzes/search?name=pres"
# doit contenir "Les fleurs des prés" et totalElements = 1
```

## 6. Reformulation de V12

La recherche insensible aux accents **fonctionne sur le code de la branche** (« pres » →
« Les fleurs des prés », « FLEURS DES PRÉS » → idem). Le constat initial venait d'une
instance locale exécutant un jar antérieur au correctif ; après relance avec la procédure
ci-dessus, le comportement attendu est celui décrit ici.
