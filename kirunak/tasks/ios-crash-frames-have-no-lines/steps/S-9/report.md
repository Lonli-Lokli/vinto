# S-9 Put the iPhone and the tree back

- The iPhone (00008160-0011381420E14036): the owner put a store build of Vinto back over the proof build 1.5 (900),
  without deleting the app, so its data stayed (owner, 2026-12-07: "It's done"). `xcrun devicectl device info apps`
  could not read the phone afterwards ("not able to fulfill the requested usage assertion requirements", most likely
  locked), so the installed build number rests on the owner's word.
- The tree: the worktree `~/sources/vinto-proof-ios-crash` removed (clean, nothing uncommitted); the branch
  `proof/ios-crash-frames` deleted, its head 23023dce (the DSN fix cherry-picked) over 7c4ca740 (the
  `-vintoProof swift-early|trouble|uncaught` triggers, S-3), neither on master; `build/proof-export` and
  `build/proof-sim` went with the worktree. `git worktree list` no longer shows it.
- E-6 (offline report sent on the next launch) was not tried on the device: the owner chose to skip it and accept the
  review as it stands (2026-12-07), so review.md keeps it `needs device`.
- Found along the way: gulnya's `tools/apple-symbols-rule.mjs` refuses Vinto, whose build reads nothing outside its
  repo (owner, 2026-12-07: "Vinto should not read another private repo"). Written as the bug
  gulnya/symbols-rule-refuses-own-copy (gulnya 42671680); until it merges, Vinto's next games-core bump is refused.
