# My Maser: instructions for Claude

## Pull requests

- Right after opening any pull request in this repo, post a top-level PR comment
  (on the Conversation tab, not a line comment) with exactly:

  ```
  @coderabbitai review
  ```

  CodeRabbit's free open-source plan doesn't review this repo automatically
  (under 10 stars), so this comment is what starts its review.
- After pushing new commits to a PR you opened, post `@coderabbitai review`
  again so CodeRabbit reviews the new changes.
- If the GitHub CLI's GraphQL commands are unavailable, post the comment with
  the REST API: `gh api repos/moshe-gr/my-maser/issues/<PR number>/comments -f body='@coderabbitai review'`.

## Library documentation

- Context7 may be used to look up how a library works, before relying on memory
  for it. Ask it only general questions about the library: never send it code or
  names from this app, and nothing private, such as entries, statements or keys.
