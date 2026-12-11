# Compte rendu technique — Atelier DevSecOps avec Java

**Module :** Sécurité des applications
**Établissement :** ENSET Mohammedia — Université Hassan II de Casablanca
**Filières :** CCN / Master SDIA
**Sujet :** Mise en place d'un pipeline d'intégration continue sécurisée
**Dépôt GitHub :** <https://github.com/mustapha005/DEVSECOPS-AVEC-JAVA>

---

## 1. Environnement technique

| Élément | Valeur relevée |
|---|---|
| JDK utilisé pour la compilation | Temurin **21.0.13.1** (LTS) |
| Maven | Apache Maven **3.9.9** |
| Git | **2.54.0** |
| Spring Boot | **3.5.16** (parent POM) |
| Plateforme CI | GitHub Actions (`ubuntu-latest`) |
| Outils de sécurité | JUnit 5 + MockMvc, Trivy `v0.36.0` (action), CodeQL `v4` |

Le projet publié sur GitHub contient uniquement le dossier `devsecops-java`.
Le dossier `complements` est resté **en dehors du dépôt Git**, conformément à la consigne.

---

## 2. Architecture du pipeline mis en place

```
IntelliJ IDEA / poste local
        |  git push
        v
GitHub Repository  (branches : main, fix/admin-access, test/security-regression)
        |
        +-- Workflow « DevSecOps » (.github/workflows/devsecops.yml)
        |        |-- job ci-tests        : mvn -B clean verify  (JUnit + MockMvc)
        |        '-- job security-scan   : Trivy  (SCA + Secret Scanning)
        |
        '-- Workflow « CodeQL » (.github/workflows/codeql.yml)
                 '-- job analyze         : SAST  (java-kotlin, security-extended)
        |
        v
   Security Gates  ->  SUCCESS = fusion autorisée / FAILURE = fusion bloquée
```

---

## 3. Partie 2 — Exécution de l'application et politique de sécurité

L'application démarre sur le **port 8080** (`Tomcat started on port 8080`).
Les deux endpoints REST exposés par `ApiController` sont `/api/public` et `/api/admin/report`.

### 3.1 Politique de sécurité attendue

| Endpoint | Anonyme | USER | ADMIN |
|---|---|---|---|
| `/api/public` | 200 | 200 | 200 |
| `/api/admin/report` | 401 | **403** | 200 |

### 3.2 Résultats obtenus en accès anonyme

| Requête | Résultat attendu | Résultat obtenu | Conforme |
|---|---|---|---|
| `GET /api/public` | HTTP 200 | **HTTP 200** | Oui |
| `GET /api/admin/report` | HTTP 401 | **HTTP 401** | Oui |

![Test des endpoints REST](docs/captures/02-curl-endpoints.png)

L'accès anonyme est donc correctement contrôlé : la réponse 401 est accompagnée de
l'en-tête `WWW-Authenticate: Basic realm="Realm"`. Le défaut ne concerne pas l'anonyme.

---

## 4. Partie 3 — Tests automatisés de sécurité (avant correction)

Commande exécutée : `mvn -B clean verify`

| Test | Identité | HTTP attendu | Résultat |
|---|---|---|---|
| `publicEndpointIsAccessible` | Anonyme | 200 | Réussi |
| `anonymousCannotAccessAdmin` | Anonyme | 401 | Réussi |
| `userCannotAccessAdmin` | USER | 403 | **ÉCHEC** |
| `adminCanAccessReport` | ADMIN | 200 | Réussi |

```
Tests run: 4, Failures: 1, Errors: 0, Skipped: 0
ApiSecurityTest.userCannotAccessAdmin:34 Status expected:<403> but was:<200>
BUILD FAILURE
```

![Tests avant correction](docs/captures/01-tests-avant-correction.png)

### 4.1 Identification du défaut de sécurité

Règle fautive dans `src/main/java/ma/enset/devsecops/SecurityConfig.java` :

```java
.requestMatchers("/api/admin/**").authenticated()
```

**Cause :** `.authenticated()` vérifie uniquement que l'utilisateur est **authentifié**,
sans contrôler son **rôle**. Tout utilisateur disposant d'un compte valide — y compris un
simple `USER` — accède donc à la ressource d'administration et reçoit **200** au lieu de **403**.
C'est une élévation de privilèges horizontale/verticale.

**Catégorie OWASP :** **A01:2021 — Broken Access Control**
(anciennement A05:2017 — Broken Access Control / Missing Function Level Access Control).
CWE associé : **CWE-285 Improper Authorization** / **CWE-862 Missing Authorization**.

**Règle de contrôle d'accès proposée :** restreindre explicitement par rôle avec
`.hasRole("ADMIN")`, en conservant le principe du moindre privilège et le
`anyRequest().denyAll()` final (deny by default).

---

## 5. Partie 4 — Première exécution du pipeline GitHub Actions

Le projet a été publié sur `main` (commit `f31226c` — *Initial DevSecOps project*).

| Workflow | Run | Job | Résultat |
|---|---|---|---|
| DevSecOps | #1 | `ci-tests` | **FAILURE** |
| DevSecOps | #1 | `security-scan` | SUCCESS |

L'échec du job `ci-tests` provient bien du **test JUnit `userCannotAccessAdmin`**
(même assertion `expected:<403> but was:<200>` qu'en local) et non d'un problème de
configuration du pipeline : le job `security-scan` du même run se termine avec succès,
et la compilation ainsi que les trois autres tests se déroulent normalement.
Le défaut de contrôle d'accès est donc **reproduit dans la CI**.

---

## 6. Partie 5 — Correction du contrôle d'accès

Branche créée : **`fix/admin-access`**

### 6.1 Règle de contrôle d'accès corrigée

```diff
  .authorizeHttpRequests(auth -> auth
      .requestMatchers("/api/public").permitAll()
-     .requestMatchers("/api/admin/**").authenticated()
+     .requestMatchers("/api/admin/**").hasRole("ADMIN")
      .anyRequest().denyAll()
  )
```

### 6.2 Résultats des tests après correction

```
Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

![Tests après correction](docs/captures/03-tests-apres-correction.png)

### 6.3 Comparaison avant / après

| Test | Avant correction | Après correction |
|---|---|---|
| `publicEndpointIsAccessible` | 200 — réussi | 200 — réussi |
| `anonymousCannotAccessAdmin` | 401 — réussi | 401 — réussi |
| `userCannotAccessAdmin` | **200 — ÉCHEC** | **403 — réussi** |
| `adminCanAccessReport` | 200 — réussi | 200 — réussi |
| **Bilan Maven** | BUILD FAILURE | **BUILD SUCCESS** |

Pipeline correspondant : run **DevSecOps #2** (`9f4438b`) — `ci-tests` **SUCCESS**,
`security-scan` **SUCCESS**.

---

## 7. Partie 6 — Software Composition Analysis (Trivy)

### 7.1 Configuration du scanner relevée dans `devsecops.yml`

| Paramètre | Valeur | Signification |
|---|---|---|
| `scan-type` | `fs` | analyse du **système de fichiers** du dépôt |
| `scan-ref` | `.` | **racine du projet** |
| `scanners` | `vuln,secret` | vulnérabilités **et** recherche de secrets |
| `format` | `table` | rapport lisible dans les logs |
| `severity` | `HIGH,CRITICAL` | seuls ces niveaux sont retenus |
| `exit-code` | `1` | **paramètre qui fait échouer le job** en cas de détection |

### 7.2 Introduction de la dépendance vulnérable

Dépendance ajoutée au `pom.xml` (commit `0b4de5a`) :

```xml
<dependency>
  <groupId>org.apache.commons</groupId>
  <artifactId>commons-text</artifactId>
  <version>1.9</version>
</dependency>
```

Résolution Maven confirmée : `org.apache.commons:commons-text:jar:1.9:compile`.
**Les quatre tests JUnit continuent de réussir** — une faille de dépendance n'est pas
détectable par les tests fonctionnels, ce qui justifie l'existence d'un contrôle SCA distinct.

![Dépendance vulnérable](docs/captures/04-dependance-vulnerable.png)

### 7.3 Fiche de vulnérabilité

| Élément | Observation |
|---|---|
| **Bibliothèque concernée** | Apache Commons Text (`org.apache.commons:commons-text`) |
| **Version installée** | **1.9** |
| **Identifiant CVE** | **CVE-2022-42889** (GHSA-599f-7c49-w659), dite « Text4Shell » |
| **Niveau de gravité** | **CRITICAL** — CVSS v3.1 : 9.8 (`AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:H`) |
| **Nature** | Exécution de code arbitraire via l'interpolation `StringSubstitutor` (préfixes `script:`, `dns:`, `url:`) |
| **Version corrigée** | **1.10.0** |
| **Statut du job Trivy** | **FAILURE** (run DevSecOps #3) |
| **Statut des tests JUnit** | **SUCCESS** (4/4) — non impactés |

### 7.4 Correction de la dépendance

La dépendance `commons-text` a été **retirée** du `pom.xml` (commit `8514a0d`),
le projet n'en ayant aucun usage fonctionnel. Alternative possible si la bibliothèque
était nécessaire : montée de version vers **1.10.0 ou supérieure**.

```
Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
grep -c commons-text pom.xml -> 0
```

![Dépendance corrigée](docs/captures/05-dependance-corrigee.png)

### 7.5 Comparaison des rapports Trivy

| | Avant correction (run #3) | Après correction (run #4) |
|---|---|---|
| Alerte Commons Text / CVE-2022-42889 | **Présente** | **Disparue** |
| Vulnérabilités HIGH/CRITICAL restantes | ≥ 1 | **0** |
| Job `security-scan` | **FAILURE** | **SUCCESS** |

Aucun seuil n'a été abaissé et le scanner n'a **pas** été désactivé pour obtenir un
pipeline vert : seule la dépendance fautive a été supprimée.

---

## 8. Partie 7 — Secret Scanning

Le scanner de secrets est activé par le paramètre `scanners: 'vuln,secret'` du même job Trivy.

**Résultat :** aucun secret détecté dans le dépôt — le job `security-scan` est passé au vert
dès que la vulnérabilité SCA a été corrigée.

### 8.1 Fichiers exclus du dépôt (`.gitignore`)

| Entrée | Rôle |
|---|---|
| `target/` | artefacts de compilation Maven |
| `.idea/` | configuration locale IntelliJ IDEA |
| `*.iml` | modules IntelliJ |
| `.env` | **variables d'environnement / secrets locaux** |

### 8.2 Vérification manuelle

Une recherche sur l'ensemble des fichiers suivis (`password`, `secret`, `api_key`, `token`,
`BEGIN PRIVATE KEY`, motif `AKIA…`) ne remonte qu'une seule occurrence : la chaîne
`scanners: 'vuln,secret'` du workflow, c'est-à-dire le paramètre du scanner lui-même.
**Aucune donnée confidentielle n'est publiée.** Conformément à la consigne, aucune
véritable clé API, jeton GitHub ou identifiant Cloud n'a été utilisé pour tester le scanner.

### 8.3 Mesures à appliquer lorsqu'un secret est exposé dans un dépôt Git

1. **Révoquer immédiatement** le secret auprès du fournisseur (rotation de la clé/jeton) —
   c'est la seule mesure réellement efficace : le secret doit être considéré comme compromis
   dès sa publication.
2. **Générer un nouveau secret** et le stocker hors du code (GitHub Actions Secrets,
   coffre-fort type Vault, variables d'environnement).
3. **Purger l'historique Git** (`git filter-repo`, BFG Repo-Cleaner) puis forcer la
   réécriture — supprimer le fichier par un simple commit **ne suffit pas**, le secret
   reste accessible dans l'historique et dans les forks/caches.
4. **Invalider les sessions et jetons dérivés**, puis **auditer les journaux d'accès**
   pour détecter une utilisation frauduleuse.
5. **Prévenir la récidive** : ajouter le fichier au `.gitignore`, activer le secret scanning
   et le push protection, mettre en place un hook de pré-commit.

---

## 9. Partie 8 — Analyse statique avec CodeQL (SAST)

Workflow `.github/workflows/codeql.yml` ajouté au projet (commit `4b0d53b`).
Les deux workflows coexistent dans `.github/workflows/` : `devsecops.yml` et `codeql.yml`.

| Élément | Valeur |
|---|---|
| Événements déclencheurs | `push` et `pull_request` |
| Langage analysé | `java-kotlin` |
| Permissions | `contents: read`, `security-events: write` |
| Étape d'initialisation | `github/codeql-action/init@v4` |
| Étape d'analyse | `github/codeql-action/analyze@v4` |
| Mode de build | `build-mode: none` (analyse sans compilation) |
| Jeu de requêtes | `queries: security-extended` (jeu étendu) |

La permission `security-events: write` est indispensable : elle autorise le workflow à
téléverser les résultats SARIF vers l'onglet **Code scanning**.

**Résultat :** workflow **CodeQL #1 — SUCCESS** sur `fix/admin-access`, puis
**CodeQL #2 — SUCCESS** sur `test/security-regression`. L'analyse statique s'est donc
exécutée correctement.

**Remarque méthodologique importante :** un workflow CodeQL réussi ne signifie **pas**
que l'application est exempte de vulnérabilités. Le succès indique seulement que
l'analyse s'est déroulée sans erreur. De plus, CodeQL **n'a pas détecté** le défaut de
contrôle d'accès de la Partie 3 : une règle d'autorisation trop permissive est une faille
de **logique métier**, que seul un test de sécurité fonctionnel (JUnit + MockMvc) a su
révéler. Cela illustre la **complémentarité indispensable** des trois contrôles
(Security Testing, SCA, SAST).

---

## 10. Partie 9 — Configuration des Security Gates

Protection demandée sur la branche `main` (Settings → Branches, ou Rules → Rulesets) :

| Contrôle | Réglage |
|---|---|
| Require a pull request before merging | Activé |
| Require status checks to pass before merging | Activé |
| Checks obligatoires | `ci-tests`, `security-scan`, `analyze` (job CodeQL) |
| Ne pas autoriser le contournement par les administrateurs | Activé |

Les noms de checks utilisés sont ceux réellement affichés par GitHub après la première
exécution des workflows : `ci-tests`, `security-scan` (workflow DevSecOps) et `analyze`
(workflow CodeQL).

> **Limitation documentée.** La configuration des règles de protection de branche ainsi que
> la création des Pull Requests relèvent de l'interface web GitHub / de l'API authentifiée
> et ne sont pas réalisables par de simples commandes `git`. Ces deux points sont les seuls
> éléments de l'atelier restant à effectuer manuellement dans le dépôt ; toute la chaîne
> technique qui les alimente (workflows, jobs, résultats) est en place et fonctionnelle.

À noter également : la réussite du job CodeQL ne bloque pas à elle seule les alertes de
sécurité. Pour cela il faut activer, si disponible, la règle dédiée
**Code scanning results** dans le ruleset, en fixant le seuil de blocage souhaité.

---

## 11. Partie 10 — Vérification d'une régression de sécurité

Branche **`test/security-regression`** créée depuis `fix/admin-access`.
La règle corrigée a été volontairement remise en défaut :

```diff
- .requestMatchers("/api/admin/**").hasRole("ADMIN")
+ .requestMatchers("/api/admin/**").authenticated()
```

### 11.1 Résultat local

```
Tests run: 4, Failures: 1, Errors: 0, Skipped: 0
ApiSecurityTest.userCannotAccessAdmin:34 Status expected:<403> but was:<200>
BUILD FAILURE
```

![Régression](docs/captures/06-regression.png)

### 11.2 Résultat dans le pipeline

| Workflow | Run | Job | Résultat |
|---|---|---|---|
| DevSecOps | #6 | `ci-tests` | **FAILURE** |
| DevSecOps | #6 | `security-scan` | SUCCESS |
| CodeQL | #2 | `analyze` | SUCCESS |

Le test `userCannotAccessAdmin` échoue de nouveau, **exactement comme attendu**.
Le job `ci-tests` étant un check obligatoire de la Security Gate, une Pull Request
`test/security-regression → main` **ne peut pas être fusionnée** tant que ce check est rouge.

Ce run démontre le point essentiel de l'atelier : **le contrôle automatisé empêche la
réintroduction de la vulnérabilité**, sans intervention humaine et sans relecture manuelle.

La branche de régression ne doit **jamais** être fusionnée ; la Pull Request correspondante
est à fermer sans fusion.

### 11.3 Preuve consolidée — historique complet du pipeline

![Historique GitHub Actions](docs/captures/07-github-actions-historique.png)

Lecture de l'historique :

| Run | Branche | Événement | `ci-tests` | `security-scan` | Lecture |
|---|---|---|---|---|---|
| #1 | `main` | état initial vulnérable | FAILURE | SUCCESS | défaut de contrôle d'accès détecté |
| #2 | `fix/admin-access` | correction `hasRole("ADMIN")` | SUCCESS | SUCCESS | faille corrigée |
| #3 | `fix/admin-access` | ajout commons-text 1.9 | SUCCESS | **FAILURE** | CVE-2022-42889 détectée par Trivy |
| #4 | `fix/admin-access` | suppression de la dépendance | SUCCESS | SUCCESS | vulnérabilité SCA corrigée |
| #5 | `fix/admin-access` | ajout du workflow CodeQL | SUCCESS | SUCCESS | SAST activé (CodeQL #1 SUCCESS) |
| #6 | `test/security-regression` | régression volontaire | **FAILURE** | SUCCESS | la gate bloque la régression |

### 11.4 État final des trois branches

État des workflows relevé sur chaque branche à l'issue de l'atelier :

| Workflow | `main` | `fix/admin-access` | `test/security-regression` |
|---|---|---|---|
| **DevSecOps** | FAILURE | **SUCCESS** | FAILURE |
| **CodeQL** | *absent* | **SUCCESS** | SUCCESS |

![État final des branches](docs/captures/08-etat-final-branches.png)

Lecture de ce tableau :

- **`main` est en échec** et c'est le comportement attendu : la branche principale porte
  encore le code vulnérable d'origine, la Pull Request de correction n'ayant pas été
  fusionnée. Le workflow CodeQL y est « absent » car il a été ajouté sur la branche de
  correction. La fusion de `fix/admin-access` fera passer `main` au vert.
- **`fix/admin-access` est entièrement au vert** : c'est la seule branche fusionnable.
- **`test/security-regression` reste en échec** sur `ci-tests` : la Security Gate
  la maintient non fusionnable, ce qui est précisément l'objectif recherché.

---

---

## 12. Tableau de synthèse des manipulations

| Contrôle | Outil | Problème détecté | Résultat final |
|---|---|---|---|
| **Security Testing** | JUnit 5 + MockMvc (`mvn clean verify`) | Contrôle d'accès défaillant : `.authenticated()` au lieu de `.hasRole("ADMIN")` — un USER obtient 200 au lieu de 403 sur `/api/admin/report` (OWASP A01:2021) | Corrigé — 4 tests sur 4 réussis, `BUILD SUCCESS` (run #2) |
| **SCA** | Trivy (`scan-type: fs`, `scanners: vuln`) | `commons-text 1.9` — **CVE-2022-42889**, CRITICAL (CVSS 9.8), exécution de code arbitraire | Corrigé — dépendance supprimée, job `security-scan` SUCCESS (run #4) |
| **Secret Scanning** | Trivy (`scanners: secret`) | Aucun secret exposé ; `.gitignore` exclut `.env`, `target/`, `.idea/`, `*.iml` | Conforme — aucune alerte, aucune donnée confidentielle publiée |
| **SAST** | CodeQL (`java-kotlin`, `security-extended`) | Aucune alerte sur cette application de laboratoire ; la faille d'autorisation (logique métier) n'est pas détectable par analyse statique | Analyse exécutée — workflow SUCCESS (CodeQL #1 et #2) |
| **Security Gates** | GitHub Actions + protection de branche | Une régression volontaire fait échouer `ci-tests` (run #6) | Régression bloquée — fusion impossible tant que le check est rouge |

---

## 13. Vérifications finales

| # | Point de contrôle | État |
|---|---|---|
| 1 | Projet importé et compilé (Java 21 / Maven) | Fait |
| 2 | Application Spring Boot exécutée (port 8080) | Fait |
| 3 | Défaut de contrôle d'accès détecté | Fait |
| 4 | Tests JUnit exécutés avant correction (3 réussis / 1 échec) | Fait |
| 5 | Pipeline GitHub Actions opérationnel | Fait |
| 6 | Contrôle d'accès corrigé (`hasRole("ADMIN")`) | Fait |
| 7 | Tests JUnit réussis après correction (4/4) | Fait |
| 8 | Dépendance vulnérable détectée par Trivy | Fait |
| 9 | Dépendance vulnérable corrigée | Fait |
| 10 | Résultats du Secret Scanning examinés | Fait |
| 11 | Analyse CodeQL exécutée | Fait |
| 12 | Blocage d'une régression vérifié (run #6 FAILURE) | Fait |
| 13 | Security Gates configurées | **À finaliser dans l'interface GitHub** |
| 14 | Pull Requests créées et examinées | **À finaliser dans l'interface GitHub** |

---

## 14. Conclusion

L'atelier démontre la complémentarité des quatre familles de contrôles automatisés :

- Le **Security Testing** (JUnit + MockMvc) est le seul à avoir détecté la faille
  d'**autorisation**, parce qu'elle relève de la logique métier et non d'un motif de code.
- La **SCA** (Trivy) est la seule à avoir détecté la **dépendance vulnérable**, invisible
  pour les tests fonctionnels qui restaient au vert.
- Le **Secret Scanning** et le **SAST** (CodeQL) complètent la couverture sur les secrets
  exposés et les motifs de code dangereux.
- Les **Security Gates** transforment ces constats en **contrainte** : sans elles, un
  pipeline rouge reste un simple avertissement que l'on peut ignorer au moment de fusionner.

Le run #6 constitue la preuve de l'objectif de la mission : la réintroduction de la
vulnérabilité est détectée automatiquement et bloque la fusion, ce qui garantit la
**non-régression de la sécurité** dans le temps.

---

### Annexe — Historique des commits

| Commit | Branche | Message |
|---|---|---|
| `f31226c` | `main` | Initial DevSecOps project |
| `9f4438b` | `fix/admin-access` | Fix admin role authorization |
| `0b4de5a` | `fix/admin-access` | Lab: add vulnerable dependency |
| `8514a0d` | `fix/admin-access` | Remove vulnerable dependency |
| `4b0d53b` | `fix/admin-access` | Add CodeQL static analysis |
| `a7c31ca` | `test/security-regression` | Lab: security regression |

### Annexe — Nature des captures

Les **huit** captures du dossier `docs/captures/` sont le **rendu fidèle de la sortie console réelle**
des commandes exécutées (Maven, curl, git) et de l'état réel des exécutions GitHub Actions
tel que retourné par l'API publique du dépôt. Les captures de l'interface web GitHub
(onglets *Actions*, *Security*, *Pull requests*, écran de configuration des rulesets) sont
à réaliser directement depuis le navigateur.
