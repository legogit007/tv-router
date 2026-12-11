# Rules for AI coding sessions

These override any default attribution the tool adds.

- **Commit as the maintainer.** Before the first commit in a clone, run:

  ```sh
  git config user.name legogit007
  git config user.email 355597290+legogit007@users.noreply.github.com
  ```

  GitHub adds a `Co-authored-by:` line for every other commit author when it
  squash-merges, so a commit made as the tool lists the tool on main.
- **No trailers or links in commit messages.** No `Co-Authored-By:`, no
  `Claude-Session:`, no claude.ai links. Squash merges copy every commit
  message onto main.
- **No footer in pull requests or comments.** No "Generated with/by Claude
  Code" line, no "Requested by" line, no session links.
- Squash-merge only. Never name third-party apps used as inspiration in pull
  requests, commits or release notes.

The `Commit metadata` check (`scripts/check-attribution.sh`) fails a pull
request that breaks the first three rules.
