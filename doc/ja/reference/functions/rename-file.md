# rename-file

`(rename-file file new-name)`

`file` を `new-name` へリネーム (移動) し、3つの値を返します。補完後の新しい名前
(パス名) と、リネーム前後のファイルの [`truename`](truename.md) です。
[`merge-pathnames`](merge-pathnames.md) と同じ規則で、`file` は
`*default-pathname-defaults*` と、`new-name` はその結果とマージされるため、ファイル名
だけを渡すと元のディレクトリに留まり、型も省くと元の型が付きます。
ファイルが元の場所に残る結果になった場合は、[`delete-file`](delete-file.md) と同じく
「そもそも存在しなかった」場合も含めてエラーになります。

```console
CL-USER> (rename-file "notes.txt" "notes.bak")
#P"notes.bak"
CL-USER> (rename-file "db/2026.up.sql" "2026.down.sql")
#P"db/2026.down.sql"
CL-USER> (multiple-value-list (rename-file "notes.bak" "notes.txt"))
(#P"notes.txt" #P"/home/me/notes.bak" #P"/home/me/notes.txt")
```

## バックエンドサポート

4つのバックエンドすべてが実際にリネームします。2つのWASMバックエンドは `path_rename`
というWASIインポートを通じて移動し（Preview 1は直接、`--component` は `wasi:filesystem`
の `rename-at` 経由）、「そもそも存在しなかった」場合はどこでも
[`delete-file`](delete-file.md) と同じ `file-error` になります。
