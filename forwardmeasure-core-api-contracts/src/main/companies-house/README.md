# Companies House's specification, as published

The JSON files here are Companies House's own specification of its Public Data API, downloaded
unchanged from https://developer-specs.company-information.service.gov.uk/ . They are Crown copyright
and are not ForwardMeasure's work. The address, date and SHA-256 of each are in
`companies-house-contract-provenance.json`.

They contain errors that stop clients from being generated, or real replies from being read. The
corrected version, for the operations we use, is `companies-house.openapi.json` with
`companies-house.overlay.yaml`. It is not issued or endorsed by Companies House.

- Faults that follow a pattern are fixed by `scripts/build-companies-house-contract.py`, which counts
  each kind in the provenance file.
- Single fields are corrected in the overlay, each with its reason. Apply it before generating.

Do not edit the files here. `--download` fetches them again, `--check` proves the corrected version
is what they build, and `--drift` reports a change by Companies House.
