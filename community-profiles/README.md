# Droidoller community profiles

This folder is Droidoller’s community catalog. Each `.json` file is a controller profile that can include a touchscreen layout, control mappings, macros, and motion settings. Once a profile is merged, it appears in **Profiles → Community** in Droidoller. Tap a profile to preview it, then tap **Import profile** to add an editable copy to your library.

## Share from the app

1. Open your layout in **Profiles** and tap **Submit** in the profile header. On your first submission, tap **Fork Droidoller**, sign in to GitHub, and tap **Create fork**. Return to Droidoller and tap **My fork is ready**. If you already have a fork, tap **I already have a fork**. Droidoller remembers this on your phone. [Fork Droidoller](https://github.com/github-activity/Droidoller/fork)
2. Add an author name if you’d like. Tap **Copy JSON & open GitHub** for a new profile or **Copy JSON & edit on GitHub** when that filename already exists. Use the same GitHub account that owns the fork.
3. Paste the copied JSON beneath the prefilled filename for a new profile. For an update, replace the editor’s existing contents with the copied JSON. Tap **Commit changes…**.
4. In GitHub’s pop-up, tap **Propose changes**. On the next page, tap **Create pull request**, add a short note about the layout, and submit it.

## Submit manually on GitHub

1. Select your profile in Droidoller, then use **Profile files → Export JSON**. Transfer the file to the device where you’ll open GitHub if needed.
2. Fork this repository. In your fork, open `community-profiles/` and select **Add file → Upload files**. You can also select **Create new file** and paste the exported JSON. [Fork Droidoller](https://github.com/github-activity/Droidoller/fork)
3. Give the file a unique, descriptive name ending in `.json`, such as `kart-left-handed.json`. Upload one profile file per layout and commit the change to a branch in your fork.
4. Open a pull request into `github-activity/Droidoller` on `main`. Briefly describe the game or use case, any unusual mappings, and how you tested the layout. [GitHub’s guide to pull requests from forks](https://docs.github.com/en/pull-requests/collaborating-with-pull-requests/proposing-changes-to-your-work-with-pull-requests/creating-a-pull-request-from-a-fork)

To update your existing profile manually, open its file in your fork, choose **Edit this file**, and replace the JSON while keeping the filename. Commit and open a pull request as above.

Before submitting, try importing the exported file into Droidoller and check that the controls behave as described. The optional `description` helps people find the layout in search. The optional `author` can be a GitHub username or display name. By submitting a profile, you agree to share it under the repository’s [MIT license](../LICENSE).
