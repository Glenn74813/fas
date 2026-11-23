# Increment 45: technical documents generated from the system, and the operations guides

**Date:** 2026-10-28 · **Scope:** the documentation deliverables that can be produced from the built system:
- ERDs and the data dictionary (MP 4.3, 23-10, 23-12);
- the API specification and the migration history (MP 23-13, 23-14);
- the operations manual and the installation and deployment guide (MP 23-19, 23-23);
- the administrator guide, and the production deployment and rollback plan (MP 23-26, 23-33).

**Status:** built and tested on SQL Server 2025 (§2). Nothing is `VERIFIED` in the register. The documents still
need PCSO's review, and the manuals for end users and trainers remain (§4).

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Generated technical documents | `SchemaDocsIT` reads the schema the migrations build on SQL Server and writes `docs/technical`:<br>• **data dictionary:** one page per schema (24), covering 183 tables, 2 views and 2,393 columns. Each column has its type, nullability, keys, references, defaults and allowed values, and each table its constraints and indexes;<br>• **ERDs:** one Mermaid diagram per schema, with keys and references; other modules' tables appear with their key only;<br>• **migration history:** every script in version order, with its purpose, checked against `flyway_schema_history`;<br>• **catalogues of a new installation:** roles and their permissions, the segregation-of-duties pairs, the 38 settings and every workflow with its steps. These are read from a database freshly migrated for the purpose, so no test data appears.<br>Every table is described. The descriptions come from the migration comments, from entity Javadoc, or from `backend/src/test/resources/schema-notes.properties`, because released migrations are never edited. The test fails when any document falls behind the schema; regenerate with `-Dfas.docs.write=true`. | MP 4.3-01 to 4.3-10, 23-10, 23-12, 23-14, 23-26 |
| API specification | The OpenAPI export (`frontend/src/api/openapi.json`, kept current by `OpenApiSpecIT`) is indexed from `docs/technical/README.md` | MP 23-13 |
| Installation and deployment | `docs/ops/installation-and-deployment.md`:<br>• what is deployed;<br>• building a release;<br>• first installation step by step: database, Entra registration, secrets, bootstrap administrator, database roles, and the order of data set-up;<br>• every environment variable;<br>• the production deployment plan;<br>• rollback by restore, and why migrations are not reversed. | MP 23-23, 23-33 |
| Operations manual | `docs/ops/operations-manual.md`:<br>• health and monitoring;<br>• each background job, its interval and what happens if it fails;<br>• the alerts to act on;<br>• the nine recovery checks;<br>• daily to yearly routine tasks;<br>• common problems. | MP 23-19 |
| Administrator guide | `docs/ops/administrator-guide.md`:<br>• users, grants, segregation of duties and system clients;<br>• settings and validation rules;<br>• workflows and delegations;<br>• organization structure, the chart of accounts and posting rules;<br>• numbering and templates;<br>• imports;<br>• integrations, operations and audit.<br>It points to the generated catalogues. | MP 23-26 |

The backup guide and the secure-configuration guide of increment 42 are now recorded against MP 23-24 and 23-25.

## 2. Test evidence (run on 2026-10-28, SQL Server 2025 in Testcontainers)

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 172 | pass |
| SQL Server ITs, including the new **SchemaDocsIT**:<br>• every schema belongs to a module, and every table is described;<br>• every migration script was applied;<br>• the generated documents equal the committed ones. | 226 | pass |

No UI or API changed, so the browser suite was not rerun; its last full run is in increment 44.

## 3. Migrations

None.

## 4. What remains

All software is built. These deliverables remain:
- the user manual, trainer manual and train-the-trainer manual (MP 23-17, 23-18, 23-22);
- the UML diagrams other than the ERDs (MP 23-02 to 23-09, 23-11);
- the source-to-report lineage and the documentation of every report (MP 23-01, 23-15).

These outside parties hold the rest:
- **PCSO:** the UAT scripts and results, the data migration report and the BIR PTU records;
- **independent testers:** vulnerability assessment and penetration testing;
- **the contract:** training delivery, the rollout, the warranty and the SLA.
