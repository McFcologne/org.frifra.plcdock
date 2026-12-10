[PlcDock](../../README.md) › **Releasing**

# Releases, registries and repository settings

Where PlcDock is published, how the places are connected and what has to be set up for a release. Values of secrets
are never written down here or anywhere in the repository.

## Places

| What | Where |
| --- | --- |
| Source repository | <https://github.com/McFcologne/org.frifra.plcdock> (default branch `main`) |
| Releases (JAR and SBOM) | <https://github.com/McFcologne/org.frifra.plcdock/releases> |
| Docker image on GitHub | `ghcr.io/mcfcologne/plcdock` |
| Docker image on Docker Hub | `mcfcologne/plcdock` |
| Release notes | the section `## <version>` of `CHANGELOG.md` when the file exists, plus the commit list GitHub generates |
| Docker Hub description | [`docs/DOCKERHUB.md`](../DOCKERHUB.md), sent with every image publication |

Both registries carry the same images: `<version>` and `latest` (only for a plain `x.y.z`) as one image for `amd64` and
`arm64`. On ghcr.io the single-architecture stages `<version>-amd64` and `<version>-arm64` are visible as well.

While the repository is private, no image is published: the image jobs are skipped and a release only carries the JAR.
Use `scripts/image.sh` for a local image. Publishing starts with the first tag after the repository is made public.

## How they are connected

```
git tag vX.Y.Z  ──push──▶  GitHub Actions: Release PlcDock (.github/workflows/release.yml)
                         ├─ server        → plcdock-<version>.jar and plcdock-<version>.sbom.cdx.json (CycloneDX)
                         ├─ image         → ghcr.io/…/plcdock:<version>-<arch> (pushed from the build)
                         ├─ publish-image → ghcr.io/…:<version>, :latest
                         │                  and Docker Hub …:<version>, :latest and its description
                         │                  from docs/DOCKERHUB.md (with the secrets below)
                         └─ release       → GitHub release (draft, file uploaded, then published)
push to main / release/**, pull request  ──▶  GitHub Actions: Verify PlcDock (.github/workflows/verify.yml)
```

- The **version** comes from the Git tag: `v0.2.0` gives 0.2.0 and replaces the version of the pom for the JAR and the
  image. Create a tag on `main`: `git tag v0.2.0 && git push origin v0.2.0`.
- A run started by hand (*Actions › Release PlcDock › Run workflow*) with an existing tag publishes only that tag's
  image and leaves its release alone.
- Without Docker Hub secrets the image goes to ghcr.io only.

## Before the tag

1. `mvn verify` is green on the release branch.
2. Run the documentation: `scripts/docs.sh` (IntelliJ: *PlcDock documentation update*). It takes the pictures of the manual again into `docs/manual/images`; commit them. A full Docker build does not do this: it makes the pictures only inside the image, never in the repository.
3. `CHANGELOG.md`: `## Unreleased` becomes `## <version>`.
4. Merge the release branch, then create the tag on `main`.

## Repository settings

| Setting | Value |
| --- | --- |
| Actions › Workflow permissions | Read and write (the release and the ghcr.io package need it) |
| Secret `DOCKERHUB_USERNAME` | Docker Hub user name (optional) |
| Secret `DOCKERHUB_TOKEN` | Docker Hub access token with Read, Write, Delete (optional; the description needs Delete) |

## Image for a machine without registry access

`scripts/image.sh amd64` (or `arm64`) builds the image locally and saves it as `target/plcdock-<version>-<arch>.tar`
for `docker load -i <file>` or Synology's Container Manager > Image > Import.
