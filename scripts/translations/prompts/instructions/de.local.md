# German — app register (repo-local)

Use the **formal «Sie»** register consistently in every user-facing string
(«Ihre Gesundheitsdaten», «Öffnen Sie die App», «Prüfen Sie die Adresse»).
Never use «du»/«dein»/«dich»/«dir» or imperative du-forms.

Rationale: the app deals with health records; the family's other shipped
registers are polite/formal (Greek σας, Spanish usted, French vous, Chinese 您).

Local conformance: after translating, a grep for `\b(du|dein\w*|dich|dir)\b`
over `values-de/strings.xml` must return zero hits.
