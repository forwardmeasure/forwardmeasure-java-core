#!/usr/bin/env python3
# Licensed to the Apache Software Foundation (ASF) under one or more
# contributor license agreements. See the NOTICE file distributed with
# this work for additional information regarding copyright ownership.
# The ASF licenses this file to You under the Apache License, Version 2.0
# (the "License"); you may not use this file except in compliance with
# the License. You may obtain a copy of the License at
#
#     https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
"""Builds one OpenAPI document from the files that Companies House publishes.

Companies House publishes its Public Data API as many Swagger 2.0 files that refer to each other
through a developer's own machine (127.0.0.1:10000), with mistakes that a generator either refuses
or turns into models that cannot read a real reply. This script joins the read operations we use
and repairs those mistakes by rule, counting every repair in the provenance file. Corrections to
single fields are not made here: they are in the overlay beside the result, each with its reason.

  build-companies-house-contract.py --download   record the published files again, then build
  build-companies-house-contract.py              build from the recorded files
  build-companies-house-contract.py --check      fail if a build would change anything
  build-companies-house-contract.py --drift      fail if the published files are no longer the recorded ones
"""

import argparse
import collections
import datetime
import hashlib
import json
import pathlib
import posixpath
import re
import sys
import urllib.request

MODULE = pathlib.Path(__file__).resolve().parent.parent / "forwardmeasure-core-api-contracts"
RECORDED = MODULE / "src/main/companies-house"
RESOURCES = MODULE / "src/main/resources/META-INF/forwardmeasure"
CONTRACT = RESOURCES / "openapi/companies-house.openapi.json"
PROVENANCE = RESOURCES / "companies-house-contract-provenance.json"
PUBLISHED = (
    "https://developer-specs.company-information.service.gov.uk"
    "/api.ch.gov.uk-specifications/swagger-2.0/"
)
INDEX = "spec/swagger.json"

NOTE = (
    "A corrected copy, not the original. Companies House's published specification has errors that"
    " stop clients from being generated or real replies from being read. This version fixes them for"
    " the operations it includes. It is not issued or endorsed by Companies House, whose"
    " specification is Crown copyright and is at"
    " https://developer-specs.company-information.service.gov.uk/ ."
)

PSC = "/company/{company_number}/persons-with-significant-control"
# Every operation taken, and the name it is given: the published files name none.
OPERATIONS = {
    "/company/{companyNumber}": "getCompanyProfile",
    "/company/{company_number}/officers": "listCompanyOfficers",
    "/officers/{officer_id}/appointments": "listOfficerAppointments",
    "/company/{company_number}/filing-history": "listFilingHistory",
    "/company/{company_number}/filing-history/{transaction_id}": "getFiling",
    "/company/{company_number}/exemptions": "getExemptions",
    "/search/companies": "searchCompanies",
    PSC: "listPersonsWithSignificantControl",
    PSC + "-statements": "listPscStatements",
    PSC + "-statements/{statement_id}": "getPscStatement",
    PSC + "/corporate-entity/{notification_id}": "getCorporateEntityPsc",
    PSC + "/corporate-entity-beneficial-owner/{notification_id}": "getCorporateEntityBeneficialOwner",
    PSC + "/individual/{notification_id}": "getIndividualPsc",
    PSC + "/individual-beneficial-owner/{notification_id}": "getIndividualBeneficialOwner",
    PSC + "/legal-person/{notification_id}": "getLegalPersonPsc",
    PSC + "/legal-person-beneficial-owner/{notification_id}": "getLegalPersonBeneficialOwner",
    PSC + "/super-secure/{super_secure_id}": "getSuperSecurePsc",
    PSC + "/super-secure-beneficial-owner/{super_secure_id}": "getSuperSecureBeneficialOwner",
}

KEPT = {
    "additionalProperties", "allOf", "description", "example", "format", "items", "maximum",
    "maxItems", "maxLength", "minimum", "minItems", "minLength", "pattern", "readOnly", "title",
    "type",
}


def fetch(name):
    request = urllib.request.Request(PUBLISHED + name, headers={"User-Agent": "openapi-contract-build"})
    with urllib.request.urlopen(request, timeout=60) as reply:
        return reply.read()


def references(node):
    if isinstance(node, dict):
        for key, value in node.items():
            if key == "$ref" and isinstance(value, str):
                yield value
            else:
                yield from references(value)
    elif isinstance(node, list):
        for value in node:
            yield from references(value)


def resolve(reference, current):
    """The recorded file and the place in it that a reference means."""
    target, _, fragment = reference.partition("#")
    if not target:
        return current, fragment
    absolute = re.search(r"swagger-2\.0/(.*)$", target)
    if absolute:
        return posixpath.normpath(absolute.group(1)), fragment
    if "://" in target:
        raise SystemExit(f"{current} refers outside the published files: {reference}")
    return posixpath.normpath(posixpath.join(posixpath.dirname(current), target)), fragment


def download():
    """Every file reachable from the index, exactly as published."""
    files, waiting = {}, [INDEX]
    while waiting:
        name = waiting.pop()
        if name in files:
            continue
        if name.startswith(("/", "..")):
            raise SystemExit(f"A reference leaves the published directory: {name}")
        files[name] = fetch(name)
        waiting += [resolve(ref, name)[0] for ref in references(json.loads(files[name]))]
    return files


class Contract:
    def __init__(self, files):
        self.files = {name: json.loads(raw) for name, raw in files.items()}
        self.repairs = collections.Counter()
        self.schemas = {}
        self.names = {}

    def at(self, name, fragment):
        node = self.files[name]
        for part in filter(None, fragment.split("/")):
            node = node[part.replace("~1", "/").replace("~0", "~")]
        return node

    def named(self, name, fragment):
        if (name, fragment) in self.names:
            return self.names[(name, fragment)]
        file, last = posixpath.basename(name)[: -len(".json")], fragment.split("/")[-1]
        title = re.sub(r"\W", "", file[:1].upper() + file[1:] + last[:1].upper() + last[1:])
        if title in self.schemas:
            raise SystemExit(f"Two published schemas would both be named {title}")
        self.names[(name, fragment)] = title
        self.schemas[title] = None
        self.schemas[title] = self.schema(self.at(name, fragment), name)
        return title

    def schema(self, node, current):
        if isinstance(node, list):
            return [self.schema(entry, current) for entry in node]
        if not isinstance(node, dict):
            return node
        if isinstance(node.get("$ref"), str):
            return {"$ref": "#/components/schemas/" + self.named(*resolve(node["$ref"], current))}
        out = {}
        for key, value in node.items():
            if key == "properties":
                out[key] = {
                    self.field(name): self.schema(self.listed(name, each), current)
                    for name, each in value.items()
                }
            elif key == "type" and value == "date":
                out.update(type="string", format="date")
                self.repairs["type 'date' is a string with a format"] += 1
            elif key == "type" and value == "list":
                out["type"] = "array"
                self.repairs["type 'list' is an array"] += 1
            elif key == "enum" and isinstance(value, list):
                # Companies House adds values. A closed list would stop a reply from loading.
                out["x-published-values"] = value
                self.repairs["closed list of values kept as a note"] += 1
            elif key == "required" and isinstance(value, list):
                self.repairs["list of required fields dropped: real replies omit them"] += 1
            elif key == "readOnly" and not isinstance(value, bool):
                self.repairs["readOnly that is not true or false dropped"] += 1
            elif key in KEPT:
                out[key] = self.schema(value, current)
            else:
                self.repairs[f"keyword with no meaning here dropped: {key}"] += 1
        return self.shaped(out)

    def field(self, name):
        """A field's name; one that we cannot repair would be lost without a word on every reply."""
        if name.endswith(":"):
            self.repairs["colon at the end of a field's name dropped"] += 1
            name = name[:-1]
        if not re.fullmatch(r"[A-Za-z0-9_-]+", name):
            raise SystemExit(f"Not a name that a reply could use: {name!r}")
        return name

    def listed(self, name, node):
        """A page of results holds its entries in 'items', which is a list whatever is declared."""
        if name == "items" and node.get("type") == "object" and isinstance(node.get("items"), dict):
            self.repairs["page of results declared as one object"] += 1
            return {**node, "type": "array"}
        return node

    def shaped(self, out):
        if isinstance(out.get("items"), list):
            out["items"] = out["items"][0]
            self.repairs["items given as a list of one"] += 1
        if out.get("type") == "array" and not out.get("items"):
            out["items"] = {"type": "string"}
            self.repairs["array that does not say of what: strings"] += 1
        if "x-published-values" in out and "type" not in out:
            out["type"] = "string"
            self.repairs["list of values that does not say of what: strings"] += 1
        if out.get("type", "object") == "object" and isinstance(out.get("items"), dict):
            fields = out.pop("items")
            self.repairs["object described under items"] += 1
            if "properties" not in out:
                return fields
        if "properties" in out and out.get("type", "object") != "object":
            self.repairs[f"object declared as {out['type']}"] += 1
            out["type"] = "object"
            out.pop("format", None)
        return out

    def parameters(self, operation, path, current):
        out = []
        for given in operation.get("parameters", []):
            if "$ref" in given:
                given = self.at(*resolve(given["$ref"], current))
            place, name = given["in"], given["name"]
            if place not in ("path", "query"):
                self.repairs[f"parameter in {place} dropped"] += 1
                continue
            name = "company_number" if name == "companyNumber" else name
            if place == "path" and "{" + name + "}" not in path:
                self.repairs["path parameter that is not in the path dropped"] += 1
                continue
            kind = given.get("type", "string")
            if name in ("items_per_page", "start_index") and kind != "integer":
                kind = "integer"
                self.repairs["paging parameter is a number"] += 1
            if kind not in ("string", "integer", "boolean", "number"):
                self.repairs[f"parameter of type {kind} is a string"] += 1
                kind = "string"
            required = place == "path" or name == "q"
            if given.get("required") and not required:
                self.repairs["optional parameter marked required"] += 1
            out.append(
                {"name": name, "in": place, "required": required, "schema": {"type": kind},
                 "description": given.get("description", "")}
            )
        for name in re.findall(r"\{(\w+)\}", path):
            if name not in [each["name"] for each in out]:
                out.append({"name": name, "in": "path", "required": True, "schema": {"type": "string"}})
                self.repairs["path parameter that was not declared"] += 1
        return out

    def build(self):
        paths = {}
        for published, name in OPERATIONS.items():
            entry, current = self.files[INDEX]["paths"][published], INDEX
            if "$ref" in entry:
                current, fragment = resolve(entry["$ref"], INDEX)
                entry = self.at(current, fragment)
            # A whole file can stand for one path.
            if "get" not in entry:
                entry = entry["paths"][published]
            operation, path = entry["get"], published.replace("companyNumber", "company_number")
            answer = operation["responses"]["200"]
            paths[path] = {
                "get": {
                    "operationId": name,
                    "summary": operation.get("summary", name),
                    "tags": ["CompaniesHouse"],
                    "parameters": self.parameters(operation, path, current),
                    "responses": {
                        "200": {
                            "description": answer.get("description") or "Found",
                            "content": {
                                "application/json": {"schema": self.schema(answer["schema"], current)}
                            },
                        }
                    },
                }
            }
            self.repairs["operation named"] += 1
        return {
            "openapi": "3.1.0",
            "info": {
                "title": "Companies House Public Data API, corrected by ForwardMeasure",
                "version": self.files[INDEX]["info"]["version"],
                "description": NOTE + " Built by scripts/build-companies-house-contract.py. Do not edit.",
            },
            "servers": [{"url": "https://api.company-information.service.gov.uk"}],
            "security": [{"key": []}],
            "paths": paths,
            "components": {
                "securitySchemes": {
                    "key": {
                        "type": "http",
                        "scheme": "basic",
                        "description": "The API key as the user name, with no password.",
                    }
                },
                "schemas": self.schemas,
            },
        }


def text(value):
    return json.dumps(value, indent=2, ensure_ascii=False) + "\n"


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def outputs(files, retrieved):
    contract = Contract(files)
    built = text(contract.build())
    provenance = {
        "companies-house.openapi.json": {
            "author": "Companies House; joined and repaired by scripts/build-companies-house-contract.py",
            "description": NOTE,
            "documentation": "https://developer-specs.company-information.service.gov.uk/",
            "sha256": digest(built.encode()),
            "repairs": dict(sorted(contract.repairs.items())),
            "published_files": [
                {"url": PUBLISHED + name, "retrieved": retrieved, "sha256": digest(files[name])}
                for name in sorted(files)
            ],
        }
    }
    return {CONTRACT: built, PROVENANCE: text(provenance)}


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    mode = parser.add_mutually_exclusive_group()
    for option in ("download", "check", "drift"):
        mode.add_argument("--" + option, action="store_true")
    options = parser.parse_args()

    if options.download:
        files = download()
        for old in RECORDED.rglob("*.json"):
            old.unlink()
        for name, raw in files.items():
            (RECORDED / name).parent.mkdir(parents=True, exist_ok=True)
            (RECORDED / name).write_bytes(raw)
        retrieved = datetime.date.today().isoformat()
    else:
        files = {
            path.relative_to(RECORDED).as_posix(): path.read_bytes()
            for path in RECORDED.rglob("*.json")
        }
        recorded = json.loads(PROVENANCE.read_text())["companies-house.openapi.json"]["published_files"]
        retrieved = recorded[0]["retrieved"]
        if {PUBLISHED + name: digest(raw) for name, raw in files.items()} != {
            each["url"]: each["sha256"] for each in recorded
        }:
            raise SystemExit("The recorded files are not the ones the provenance names")

    if options.drift:
        now = download()
        changed = sorted(n for n in now.keys() | files.keys() if now.get(n) != files.get(n))
        if changed:
            raise SystemExit("Companies House has changed: " + ", ".join(changed))
        return
    for path, content in outputs(files, retrieved).items():
        if not options.check:
            path.write_text(content)
        elif not path.exists() or path.read_text() != content:
            raise SystemExit(f"{path.name} is not what its sources build")


if __name__ == "__main__":
    sys.exit(main())
