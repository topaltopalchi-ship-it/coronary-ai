# SYNTAX scoring implementation status

## Existing SYNTAX Score I research engine

The development branch already contains coronary segment weight tables, lesion-level rules and auditable modifier breakdowns, CTO/bifurcation/trifurcation/ostial/tortuosity/calcification/thrombus inputs, diffuse/small-vessel observations, lesion grouping review gates, and unit tests.

Inputs are specialist-entered/confirmed. The engine does not infer lesion anatomy from angiography pixels. Results remain research-only.

## Original SYNTAX Score II input contract

SyntaxScoreIIInput captures the original model's clinical inputs alongside a confirmed anatomical SYNTAX I score: age, sex, creatinine clearance, LVEF, left main disease, peripheral vascular disease, and COPD.

Both clinical inputs and the anatomical score require explicit specialist confirmation before the input is marked ready.

This contract does not calculate SYNTAX Score II. No numerical risk or PCI-vs-CABG outcome prediction is enabled. A verified published coefficient implementation, exact endpoint definitions, and independent reference-case tests are required first. Do not label this as SYNTAX Score 2020.

## Next implementation gates

1. Verify SYNTAX I segment weights and every lesion modifier against the official scoring manual/reference cases.
2. Add reference-case golden tests and compare against a trusted calculator/reference implementation.
3. Implement image-to-segment/lesion extraction with a mandatory specialist correction screen.
4. Implement original SYNTAX Score II coefficients only after source/version verification.
5. Keep SYNTAX Score 2020 as a separate model/version.
6. Do not generate clinical recommendations until prospective external validation and clinical governance are complete.
