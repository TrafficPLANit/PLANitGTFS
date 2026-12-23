# PLANitGTFS

![Master Branch](https://github.com/TrafficPLANit/PLANit/actions/workflows/maven_master.yml/badge.svg?branch=master)
![Develop Branch](https://github.com/TrafficPLANit/PLANit/actions/workflows/maven_develop.yml/badge.svg?branch=develop)

Provides a lightweight GTFS API to access GTFS file in a memory model form. 

> Implementation of PLANitGTFS is partially funded by the University of Sydney and the Australian Transport Research Cloud ([ATRC](https://ardc.edu.au/project/australian-transport-research-cloud-atrc/)). ATRC is a project instigated by the Australian Research Data Cloud ([ARDC](www.ardc.edu.au)).

## Settings files

The GTFS readers' settings can be made from YAML settings files, headed `planitGtfsReaderSettings: 1`.
How the files, their keys and the annotations behind them work is explained in the
[PLANitUtils technical readme](https://github.com/TrafficPLANit/PLANitUtils/blob/develop/technical_readme.md).

A minimal file:

```yaml
planitGtfsReaderSettings: 1
country: Australia
inputSource: sydney_gtfs.zip
```

made into settings and used with

```java
// inputSource: the GTFS feed to read, a zip file or a folder
var settings = GtfsIntermodalReaderSettings.createFromYaml(
    List.of(SettingsSource.ofFile(Path.of("gtfs_reader.yaml"))));
// networkAndZoningReader reads the network and zoning the services and stops are added to,
// such as an OSM intermodal reader
var reader = GtfsIntermodalReaderFactory.create(settings, networkAndZoningReader);
```

A relative path in a file is read against the folder of that file. The list can hold several files, applied in
order, so a later file changes what an earlier one set.

Every key with its description and default, a starting point for a file of your own, is written by

```java
new GtfsIntermodalReaderSettings().writeToYamlFile(Path.of("gtfs_reader_defaults.yaml"),
    SettingsFileContentType.ALL_KEYS, true, true);
```

with any of these settings classes:

| Reads | Settings class |
|---|---|
| the services | `GtfsServicesReaderSettings` |
| the stops | `GtfsZoningReaderSettings` |
| both | `GtfsIntermodalReaderSettings` |

Keys without a default, such as `inputSource`, are written commented out, to fill in.

### Full defaults files

For every settings file this repository supports, each reader or writer on its own and the combined ones, the full
defaults file is included in `src/main/resources/settings/defaults/converter`, and packaged with the jar under
`settings/defaults/converter`:

- `reader/gtfs_intermodal_reader_defaults.yaml`
- `reader/gtfs_services_reader_defaults.yaml`
- `reader/gtfs_zoning_reader_defaults.yaml`

Each holds every key, with its description and its global default, grouped by how often it is needed: standard,
common, uncommon and rare. Keys without a default are written commented out, to fill in. A combined file gives the keys
of each reader or writer it holds inline, so no file names another. Copy one as the start of a file of your own, or look
a key up in it. The tests check the settings against these files, and the settings reference on the PLANit website is
made from them, so they always match the release they ship with. To write one for another country, make the settings
for that country and write them as above.

### Keys in other files

The full defaults files give every key inline. In a file of your own, a section, or a key giving nested settings, can
name another settings file instead of giving its keys, or a list of files and keys applied in order, and a file can
name files to apply first under `settingsFiles`. This works the same for every PLANit converter, and is explained on
the [Settings files](https://www.goplanit.org/docs/settings-files/) page of the PLANit website, which also offers every
full defaults file for download.

## Development

Repository is LFS enabled for *.zip files, mainly for testing purposes.

### LFS

When dealing with LFS, and getting issues still after installing it and adding (new) file types. This might be due to not having migrated properly. Consider running (replace *pbf with the file type added). This should retroactively fix the repos to support LFS for the given type and should avoid this error when comitting afterwards.

'''
git lfs migrate import --include="*.zip"
'''

### Maven build 

PLANit GTFS has the following PLANit specific dependencies (See pom.xml):

* planit-parentpom
* planit-core
* planit-io
* planit-utils

Dependencies (except parent-pom) will be automatically downloaded from the PLANit website, (www.repository.goplanit.org)[https://repository.goplanit.org], or alternatively can be checked-out locally for local development. The shared PLANit Maven configuration can be found in planit-parent-pom which is defined as the parent pom of each PLANit repository.

> When developing on multiple PLANit projects locally, including the parent-pom; make sure you install the PLANitParentPom pom.xml before conducting a Maven build (in for example Eclipse), otherwise it resorts to the online repository rather then the local one.

### Maven deploy

Distribution management is setup via the parent pom such that Maven deploys this project to the PLANit online repository (also specified in the parent pom). To enable deployment ensure that you setup your credentials correctly in your settings.xml as otherwise the deployment will fail.

### Git Branching model

We adopt GitFlow as per https://nvie.com/posts/a-successful-git-branching-model/
