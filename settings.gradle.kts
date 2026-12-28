// Two repositories, each only for its own groups: nothing can come from the other one instead.
pluginManagement {
    repositories {
        google {
            content {
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("androidx")
                includeGroup("com.google.testing.platform")
            }
        }
        mavenCentral {
            content {
                excludeGroupAndSubgroups("com.android")
                excludeGroupAndSubgroups("androidx")
                excludeGroup("com.google.testing.platform")
            }
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google {
            content {
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("androidx")
                includeGroup("com.google.testing.platform")
            }
        }
        mavenCentral {
            content {
                excludeGroupAndSubgroups("com.android")
                excludeGroupAndSubgroups("androidx")
                excludeGroup("com.google.testing.platform")
            }
        }
    }
}
rootProject.name = "SampleSync"
include(":app")
