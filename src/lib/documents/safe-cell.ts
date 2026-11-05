/**
 * Neutralise une chaîne destinée à une cellule de tableur (injection de formule, CWE-1236).
 * ExcelJS écrit les chaînes comme du texte, mais une cellule commençant par `=`, `+`, `-`, `@`,
 * une tabulation ou un retour chariot redevient une formule si elle est rééditée ou si le fichier
 * est converti en CSV : on la préfixe d'une apostrophe (recommandation OWASP).
 */
export function safeCell(value: string): string {
  return /^[=+\-@\t\r]/.test(value) ? `'${value}` : value;
}
