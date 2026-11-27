# ADR-0032 — Un paquet `internal` plat par module, des classes nommées par rôle

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (E1 à E8) ; remplace ADR-0012 |
| Date | 2026-11-26 (consigne une pratique suivie depuis E1) |
| Décideurs | Architecture logicielle ; responsable de l'équipe de développement |
| Exigences et contraintes liées | ENF-MAINT-01, ENF-MAINT-02 ; 1.2 C-ORG-01 ; remplace ADR-0012 |

## Contexte et problème

ADR-0012 (décision D3 du blueprint) prévoyait quatre sous-paquets sous `internal` : `web`, `application`, `domain`
et `persistence`. Il prévoyait aussi un domaine annoté pour JPA.

Le code construit en E1 à E8 a suivi une autre forme. Chaque module a un seul paquet `internal`, et JPA n'est pas
utilisé (ADR-0026). Le registre déclarait pourtant ADR-0012 « mis en œuvre » : la décision doit être consignée telle
qu'elle est appliquée.

## Critères de décision

- Frontières de modules vérifiées par Spring Modulith (`ModularityTests`) : seul le paquet racine d'un module est
  visible des autres
- Simplicité pour une équipe d'une personne (1.2, C-ORG-01) ; modules de 3 à 15 classes
- Règles sensibles testables sans Spring (scellement, totaux, contrôles)

## Options envisagées

1. Un paquet `internal` plat, des classes nommées par rôle, un sous-paquet seulement pour un ensemble de règles pures
   d'une certaine taille (retenue)
2. Les quatre sous-paquets d'ADR-0012
3. Une architecture hexagonale complète (ports et adaptateurs, jMolecules)

## Décision

Option 1.

- **Racine du module : son API publique.** On y trouve l'interface d'API (`Absences`, `Referential`,
  `Timesheets`…), les records échangés et les événements.
- **`internal` : tout le reste, à plat.** Les classes sont nommées par rôle :
  - `…Controller` pour les points d'entrée REST ;
  - `…Service` pour les écritures transactionnelles et les autorisations ;
  - `…Queries` / `…Repository` pour le SQL avec `JdbcClient` ;
  - `…Retention` pour l'implémentation de `Purgeable`.

  Les règles sont des records ou des fonctions pures (`Rules`, `Capacity`, `Scope`).
- **Sous-paquet** seulement pour un ensemble de règles pures assez grand pour être isolé et testé seul :
  aujourd'hui `timesheet/internal/sealing` (contenu canonique, JSON, codes d'authenticité, golden tests).

## Conséquences

- Positives :
  - la navigation est immédiate et il n'y a pas de couche vide ;
  - la frontière qui compte, entre la racine du module et `internal`, est vérifiée à chaque build ;
  - les règles pures restent testables sans Spring.
- Négatives / coûts acceptés :
  - rien n'empêche un contrôleur d'appeler directement un `…Queries`. La convention de nommage et la revue de code en
    tiennent lieu ;
  - un module qui grossirait au-delà d'une vingtaine de classes devra être découpé à nouveau, par un nouvel ADR.
- À surveiller :
  - la taille des modules `timesheet` et `notification`, les plus gros ;
  - toute règle métier écrite dans un contrôleur.

## Options écartées

- **Quatre sous-paquets (ADR-0012)** : avec 3 à 15 classes par module, la plupart des sous-paquets n'auraient
  qu'une ou deux classes. Leur seul rôle aurait été de séparer des responsabilités déjà visibles dans le nom des
  classes.
- **Architecture hexagonale complète** : elle double le nombre de types (ports, adaptateurs) pour un domaine
  modeste. Elle avait déjà été écartée par ADR-0012.
