# Contributing to eXist-db
We welcome everyone to contribute to eXist-db. We will consider each individual contribution on its own merits.
We strongly suggest that you join the [eXist-db Slack Workspace](https://exist-db.slack.com), so that you can collaborate with the eXist-db community. It is often valuable to discuss a potential contribution before undertaking any work.

We follow a "Hub and Spoke" like development model; therefore you should fork our eXist-db repository, work on branches within your own fork, and then send pull requests for your branches to our GitHub repository.

## Branch Naming
eXist-db develops each major version line on its own branch. Changes reach these branches through pull requests.

The names of each branch should reflect their purpose, the following branches may be of interest:
* `develop` - the main line of development for the next version of eXist-db.
* `master` - reflects the `tag` of the last released version of eXist-db.

There are also branches that enable us to backport hot-fixes and features to older major versions of eXist-db, so that we might release small updates occasionally.
* `develop-4.x.x` - development of the 4.x.x version line of eXist-db, mostly now only used for hot-fixes.
* `develop-5.x.x` - development of the 5.x.x version line of eXist-db.
* `develop-6.x.x` - development of the 6.x.x version line of eXist-db.

When contributing to eXist-db you should branch one of the development branches above, your branch should be named in one of two ways:

* `feature/<name-of-my-feature>`
    This naming convention should be used when contributing new features to eXist-db. For example `feature/xquery31-sliding-window`
* `hotfix/<name-of-my-fix>`
  This naming convention should be used when contributing bug fixes to eXist-db. For example `hotfix/memory-leak-xquery-context`

Additionally, if you are back-porting a feature or bug fix to a previous version of eXist-db, you should prefix your branch name with a `V.x.x/` where `V` is the major version number, for example: `6.x.x/feature/xquery31-sliding-window`.

## Code Formatting
All new Java code is expected to be formatted inline with the [IntelliJ Default Style for Java code](https://www.jetbrains.com/help/idea/configuring-code-style.html#configure-code-style-schemes). 


## Commit Messages
Commits to eXist-db by developers *should* follow the Git [Commit Guidelines](https://git-scm.com/book/en/v2/Distributed-Git-Contributing-to-a-Project#_commit_guidelines). In addition the summary line of the commit message *must* be prefixed with a label from our controlled list that helps us to better understand the commit and also to generate Change Logs.

### Commit Labels
Our controlled list of commit labels that should be prefixed to each commit summary is:

* `[feature]`
    This should be used when a commit adds a new feature.
* `[bugfix]`
    This should be used when a commit addresses a bug or issue.
* `[refactor]`
    This should be used when a commit is simply refactoring existing code.
* `[optimize]`
    This should be used when a commit is refactoring existing code to provide a performance and/or memory optimization.
* `[ignore]`
    This should be used when code is cleaned up by automated means, e.g. reformatting.
* `[doc]`
    This should be used for documentation.
* `[test]`
    This should be used when a commit solely contains changes to existing tests or adds further tests.
* `[ci]`
    This should be used when a commit solely makes changes to CI configuration.

Keep the summary line under 72 characters. The body, wrapped at 72, says in a few short paragraphs why the change is needed; leave out the story of the investigation and the list of files changed, the diff shows those.

Reference each GitHub issue a commit touches in the footer, after the body: `Closes #<number>` when the commit fixes it, `See #<number>` when it fixes part of it or is related.

### Commit Message Example
For example, here is a correctly formatted commit message:

```
[bugfix] Fix relative paths in EXPath classpath.txt files

We now store the path of Jar files in each EXPath Package's
`.exist/classpath.txt` file relative to the package's `content/`
sub-folder.

Closes #4901
```

## Issues
Before you file an issue or start work on a fix, search the open issues and pull requests for the same problem, and the closed issues for an earlier decision or a regression:

```bash
gh issue list --repo eXist-db/exist --state all --search "<keywords>"
gh pr list --repo eXist-db/exist --state open --search "<keywords>"
```

If an issue already describes the problem, add to it instead of filing a new one; if an open pull request already fixes it, review it or build on it. A new issue says what happens, the smallest query or steps that show it, and what was expected; theories and investigation notes go in a comment. When a change fixes only part of an issue, say in a comment on the issue what remains.

## Pull Requests and Code Review
Pull requests are reviewed and tested before they're merged by the eXist-db Core Development Team.
We have a policy around how pull requests are reviewed in a timely and fair manner. That policy is available here - [Community Code Review and Merge Policy for the exist-db/exist Git Repository](PR-CODE-REVIEW-POLICY.md). 
Worth restating, is the one "golden rule", even within the Core Team, **no developer should merge their own pull request**. This simple-but-important rule ensures that at least two people have considered the change.

### Pull Request Description
A pull request description includes a summary, why the change matters to users (below), what changed per area, spec references where they apply, an XQTS before/after table for conformance work, and a test plan. Link the issues instead of restating them, use a before/after table instead of paragraphs where you can, and do not repeat the commit messages. Reference the issues as in commit messages: `Closes #<number>` or `See #<number>`.

#### Why, and what users notice
Right after the summary, add a `## Why, and what users notice` section in plain words, for a reader who does not know the code:

- Who was affected, and what they saw before: a wrong or empty answer, an error, a hang, slowness.
- What they will notice after the change.
- Any behaviour change, and what to do about it: a setting, a query to rewrite, a reindex.
- If users will notice nothing, say so, and say who the change is for.

Keep it to two to four sentences. Leave out internal class names unless users meet them, and back any number with a measurement in the pull request. For example:

> With LDAP login, creating a new LDAP-backed account or group recursed endlessly: the request hung until it timed out, and the log filled with "Initializing LDAP context". Creating LDAP accounts and groups works again.

> Under concurrent queries and updates, a document update could now and then fail with a `NullPointerException` from query bookkeeping that has nothing to do with the update. That spurious error goes away; nothing else changes.

Although the following are taken from our [Developer Manifesto](http://www.exist-db.org/exist/apps/doc/devguide_manifesto.xml "eXist Project Developer Manifesto") and [Code Review Guide](http://www.exist-db.org/exist/apps/doc/devguide_codereview.xml "eXist Project Code Review Guide"), the main things that get a pull request accepted are:

-   **Only change what you need to.** If you must reformat code, keep it in a separate commit to any syntax or functionality changes.
-   **Test.** If you fix something prove it, write a test that illustrates the issue and validate the test. If you add a new feature it also requires tests, so that we can understand its intent and try to avoid regressions in future as much as possible.
-   **Make sure the appropriate licence header appears at the top of your source code file.** We use [LGPL v2.1](http://opensource.org/licenses/LGPL-2.1 "The GNU Lesser General Public License, version 2.1") for eXist-db and *strongly* encourage that, but ultimately any compatible [OSI approved license](http://opensource.org/licenses "Open Source Licenses") without further restrictions may be used.
-   **Run the full eXist test suite.** We don't accept code that causes regressions. This will also be checked in CI.


## Security Issues
***If you find a security vulnerability, do NOT open an issue.***

Any security issues should be submitted directly to <security@exist-db.org>.  In order to determine whether you are dealing with a security issue, ask yourself these two questions:

*   Can I access something that's not mine, or something I shouldn't have access to?
*   Can I disable something for other people?

If the answer to either of those two questions are "yes", then you're probably dealing with a security issue. Note that even if you answer "no" to both questions, you may still be dealing with a security issue, so if you're unsure, just email us at <security@exist-db.org>.

## Versions and Releases
eXist follows a Semantic Versioning scheme, this is further documented in the [eXist Versioning Scheme and Release Process](exist-versioning-release.md) document.

### Porting during Release Candidate development phase
When developing one or more stable release lines and/or a release-candidate in parallel, this may require commits to be both back- and forward-ported until the release-candidate has become the next stable release.

In these circumstances pull request(s) for the same purpose may be opened multiple times against different `develop`* branches.

#### Backport
Assuming the stable is `6.x.x` and the RC is `7.x.x`
-   create a second branch `6.x.x/feature/<name-of-my-feature>` based off `develop-6.x.x`
-   [`cherry-pick`](https://git-scm.com/docs/git-cherry-pick) your commits from `feature/<name-of-my-feature>` into `6.x.x/feature/<name-of-my-feature>`
-   open a second PR from `6.x.x/feature/<name-of-my-feature>` against `develop-6.x.x` mentioning the original PR in the commit message

### Forward-port
Works just as backport but with `feature/<name-of-my-feature>` and `develop`


## Syncing a Fork
Your fork will eventually become out of sync with the upstream repo as others contribute to eXist. To pull upstream changes into your fork, you have two options:

1.  [Merging](https://help.github.com/articles/syncing-a-fork).
2.  Rebasing.

Rebasing leads to a cleaner revision history which is much easier to follow and is our preferred approach. However, `git rebase` is a very sharp tool and must be used with care. For those new to rebase, we would suggest having a backup of your local (and possibly remote) git repos before continuing. Read on to learn how to sync using rebase.


#### Rebase Example
Lets say that you have a fork of eXist-db's GitHub repo, and you have been working in your feature branch called `feature/my-feature` for some time, you are happy with how your work is progressing, but you want to sync so that your changes are based on the latest and greatest changes from eXist-db. The way to do this using `git rebase` is as follows:

1.  If you have any un-committed changes you need to stash them using: `git stash save "changes before rebase"`.

2.  If you have not added eXist-db's GitHub as an upstream remote, you need to do so once by running `git remote add upstream https://github.com/exist-db/exist.git`. You can view your existing remotes, by running `git remote -v`.

3.  You need to fetch the latest changes from eXist-db's GitHub: `git fetch upstream`. This will not yet change your local branches in any way.

4.  You should first sync your `develop` branch with eXist-db's `develop` branch. As you always work in feature branches, this should a simple fast-forward by running: `git checkout develop` and then `git rebase upstream/develop`.
    1.  If all goes well in (4) then you can push your `develop` branch to your remote server (e.g. GitHub) with `git push origin develop`.

5.  You can then replay your work in your feature branch `feature/my-feature` atop the lastest changes from the `develop` branch by running: `git checkout feature/my-feature` and then `git rebase develop`.
    1.  Should you encounter any conflicts during (5) you can resolve them using `git mergetool` and then `git rebase --continue`.
    2.  If all goes well in (5), and take care to check your history is correct with `git log`, then you can force push your `feature/my-feature` branch to your remote server (e.g. GitHub) with `git push -f origin feature/my-feature`. *NOTE* the reason you need to use the `-f` to force the push is because the commit ids of your revisions will have changed after the rebase.

Note that it is worth syncing your branches that you are working on relatively frequently to prevent any large rebases which could lead to resolving many conflicting changes where your branch has diverged over a long period of time.

## From Fork to Pull Request
Plain Git is all you need:

1.  Fork the repository on GitHub and `git clone` your fork.
2.  Add the eXist-db repository as a remote, once: `git remote add upstream https://github.com/eXist-db/exist.git`
3.  Start your branch from the current development branch, named as described in [Branch Naming](#branch-naming):

    ```bash
    git fetch upstream
    git switch -c feature/my-feature --no-track upstream/develop
    ```

4.  Commit your work. We like small, atomic commits that don't mix concerns, see [Commit Messages](#commit-messages).
5.  Before you open the pull request, make sure your branch is based on the latest `develop`, see [Syncing a Fork](#syncing-a-fork).
6.  Push the branch to your fork: `git push -u origin feature/my-feature`
7.  Open a pull request on GitHub from your branch against our `develop` branch.
8.  Once the pull request is merged, delete your branch and sync your `develop` branch.
