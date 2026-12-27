# Publishing MAnimals

The plugin and add-on API have independent versions. A push to `main` runs checks only.
Use **Actions → Plugin release** or **API release → Run workflow** on `main` to rehearse
without registry credentials or uploads. The plugin preview prints its notes and SHA-256;
the API preview installs the API in the runner's local Maven repository.

## Before the first tag

Enable GitHub Actions under **Settings → Actions → General** before running the previews.
Tags pushed while Actions is disabled do not start a release retroactively.

- Check the [manual scenarios](v0.1.md) and [project pages](modrinth.md).
  Configure Hangar channels `Release` and `Beta`. Complete project review on each site
  separately; uploading a file does not guarantee a public listing.
- Set Actions variables `MODRINTH_PROJECT_ID`, `HANGAR_OWNER`, `HANGAR_PROJECT` and
  repository secrets `MODRINTH_TOKEN` and `HANGAR_API_KEY` with version upload access.
  GitHub Releases uses the workflow's built-in token.
- For the API, verify `io.github.mrroxandi` in Central Portal. Set `MAVEN_CENTRAL_USERNAME`
  and `MAVEN_CENTRAL_PASSWORD` to a Portal user token pair. Store the ASCII-armored private
  signing key in `SIGNING_KEY` and its passphrase in `SIGNING_PASSWORD`. Back up the key
  and revocation certificate offline. The API tag workflow sends the public certificate
  to Ubuntu's keyserver. Check its identity before tagging.
- Protect release tags and review the exact commit. Use a public repository for public
  JitPack builds. Do not tag an API candidate before the [compatibility review](../api/README.md#compatibility-and-review).

## Plugin

Set `manimalsVersion` in `gradle.properties` and add a matching `## [version]` section in
`CHANGELOG.md` with nonempty notes. Keep the notes useful on all three platforms. Check
the `GAME_VERSIONS` list against the tested Paper and BetterModel versions.

| Tag example | Modrinth | Hangar | GitHub |
| --- | --- | --- | --- |
| `v0.1.0-beta.1` | beta | Beta | prerelease, not latest |
| `v0.1.0` | release | Release | latest |

Push only the intended tag after the preview succeeds. Each destination receives the
same shaded JAR and SHA-256 in the notes. Both platforms list BetterModel as optional. If an upload failed,
rerun the same workflow: the job checks existing files and skips matching uploads.
If hashes or channels differ, stop and investigate. Never move an existing tag.
For a bad release, mark it as affected, direct users to the last working build and
publish a corrected patch. Restore server data from the corresponding backup.

## API

Set `version` in `manimals-api/build.gradle.kts` and review `apiCheck` and the Truffles
example. Only a matching tag such as `api-v1.0.0` publishes the signed API to Maven
Central. Check deployment status in Central Portal before retrying a timed-out upload;
published versions are immutable. Publish a new patch for corrections.

After publication, use **one** of these Gradle Kotlin DSL options:

```kotlin
repositories { mavenCentral() }
dependencies { compileOnly("io.github.mrroxandi:manimals-api:1.0.0") }
```

JitPack builds the public tag on the first request using `jitpack.yml`. Check the
[build log](https://jitpack.io/#MrRoxandi/MAnimals) and resolve the module from a clean
consumer project before announcing availability:

```kotlin
repositories { maven("https://jitpack.io") }
dependencies { compileOnly("com.github.MrRoxandi.MAnimals:manimals-api:api-v1.0.0") }
```

For Maven Central consumers:

```xml
<dependency>
  <groupId>io.github.mrroxandi</groupId>
  <artifactId>manimals-api</artifactId>
  <version>1.0.0</version>
  <scope>provided</scope>
</dependency>
```
