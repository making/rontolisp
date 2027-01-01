# 言語との差異

サブセットであることは設計上の選択です。サブセットが受け付けるプログラムの動作が言語仕様と
異なる箇所はここに挙げたとおりで、`.wasm` の[スレッド](#threads)と、`.wasm` が書き出す
サロゲートペアの片割れの一部（後述の文字列の項）を除けば、どのバックエンドでも同じです。

## 動作が異なる点

**文字列はコードポイントの列です。** `length`、`charAt`、`substring` は Unicode の
コードポイントを数えます。言語仕様は UTF-16 のコード単位を数えるので、基本多言語面の外の
文字を含む文字列では結果が変わります。`hashCode` は仕様どおりの値です。`toCharArray` と
`chars()` は UTF-16 のコード単位を返します。それからテキストを作ると（`new String(char[])`、
文字列の連結、コード単位を追加した `StringBuilder` の `toString`）、上位サロゲートの直後の
下位サロゲートは 2 つが表す 1 文字になり、元の文字列に戻ります。`StringBuilder` は 1 つずつ
追加されたコード単位をそのまま保持するので、ペアの 2 つを 1 つずつ追加すると、`length` と
`charAt` は 2 つと数えます。`codePointAt` と `codePointBefore` は、隣り合う 2 つの片割れを
1 文字として読みます。`toUpperCase` と `toLowerCase` は 1 文字を 1 文字に変えます。
`"ß".toUpperCase()` は `ß` です（JDK は `SS` を返します）。相手のないサロゲートは UTF-8 でも
標準出力でも `?` になり、続けて出力したペアの 2 つは 2 つが表す文字になります。ここまでは JDK と
同じです。片割れが現れうるかどうかは、プログラムのソースから判断します。片割れが、計算した
数値からキャストしたものか、`StringBuilder` に追加しただけのものしかないプログラムでは、相手の
ないサロゲートは `getBytes` で 3 バイトになり、wasm では標準出力でも 3 バイトになります。
`Character.getNumericValue` は、数を表すが数字ではない文字（`'Ⅷ'`、`'²'`、`'½'`）に -1 を
返します（JDK は 8、2、-2 を返します）。

```java
void main() {
    String s = "a𝄞b";
    IO.println(s.length() + " " + s.indexOf("b") + " " + s.hashCode());
}
```

```
3 2 57834039
```

JDK は `4 3 57834039` を表示します。

**2 つのボックスの `==` は値を比較します。** ボックスは値そのものなので、同じ値のボックスは
同じオブジェクトです。言語仕様は、-128 から 127 までの値についてこれを保証し、それ以外の値に
ついても許しています。

```java
void main() {
    Integer a = 1000, b = 1000;
    Long big = 1000L;
    Object boxed = big;
    IO.println((a == b) + " " + boxed.equals(a) + " " + (boxed instanceof Long));
}
```

```
true false true
```

JDK は `false false true` を表示します。

**型引数を検査するのは、型引数と異なるクラスの値が入りうるプログラムだけです。** 言語仕様では、
型引数を通して読んだ値は、使う箇所で検査されます。型引数と異なるクラスの値が入るのは、コンパイラが
unchecked と警告する操作（警告を抑制したものを含む）か、ジェネリック型の配列の `Object[]` への代入を
通した場合だけです。プログラム自身のソースにそのどちらかがあれば、rontolisp は、そのソースが型引数を
通して読む値を JDK と同じ箇所で検査し、`ClassCastException` を投げます。ただし、参照型の配列どうし
（`String[]` と `Integer[]`）は区別しません。引数なしで作ったオブジェクトや、作ったばかりの空の配列
（`(T[]) new Object[n]`）に対する操作では値が入らないため、数えません。

ライブラリのソース、Lisp プログラムがロードする Java ファイル、そのような操作を自分のソースに
持たないプログラムでは、型を信頼します。ライブラリを通して入った、型引数と異なるクラスの値は、
そのまま使われます。`Integer` に対する `length()` や、ラムダとしての呼び出しのように、その値では
行えない操作は、この場合も `ClassCastException` を投げます。引数の数が異なるラムダの呼び出しも
同じですが、投げるのは引数を評価した後です（JDK は引数を評価する前に投げます）。引数の数が同じ
ラムダは、そのまま呼び出されます。`boolean` として読んだ値は `NullPointerException` になり、
`.wasm` モジュールはトラップで止まることがあります。
[起動処理をコンパイル時に実行したモジュール](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)では、
そのような値を渡されたメソッドが、代わりにエラーで止まることがあります。

型変数へのキャストはその境界を、型引数付きの型へのキャストはそのクラスを検査します。呼び出しが
名指すメソッドより狭い型を取るメソッドは、JDK のブリッジメソッドと同じく引数を検査します。
`((Comparable) 1).compareTo("a")` は `ClassCastException` を投げます。型引数を検査しない
プログラムでは、呼び出し先が複数のクラスにありうる場合だけ検査します。

**配列への格納は検査しません。** 配列自身の型より上の配列型を通して格納した値
（`Object[] a = new String[1]; a[0] = 1;`）は、言語仕様では `ArrayStoreException` になる場合でも
格納されます。`Array.set` が参照型の配列へ格納する参照も同じで、JDK はこれを
`IllegalArgumentException`（`array element type mismatch`）にします。

**`long`、`short`、参照型の配列のクラスは、拡大変換で記録したクラスです。** 値をこれらの配列型へ
キャストまたは判定（`instanceof`）するプログラムと、型からはクラスが決まらない値（`Object` や
`Number[]`。`String[]` のクラスは `String[]` だけです）のクラス（`getClass()`）を求めるプログラムでは、
配列の型を拡大したとき（`Object`、`Cloneable`、`Serializable` や自身より上の配列型への代入、
型パラメーターの位置への受け渡し）にクラスを記録します。それ以外のプログラムでは、
`Object` として読んだこれらの配列の `toString()` は、`long` と参照型の配列を `Object[]`、
`short` の配列を `char[]` と名付けます。

```java
void main() {
    Object names = new String[] {"a"};
    String text = names.toString();
    IO.println(text.substring(0, text.indexOf('@')));
}
```

```
[Ljava.lang.Object;
```

JDK は `[Ljava.lang.String;` と出力します。

**クラスが最初の使用時に初期化されるのは、プログラムからその違いを観測できる場合だけです。**
言語仕様では、クラスは最初に使われたときに初期化されます。rontolisp も、static 初期化が
次のいずれかを行うクラスは、最初に使われたときに初期化します。出力する、例外を投げる、
ほかのクラスの static フィールドに書き込む、ほかのクラスから「変更できない値を持つ `final`
フィールド」以外のものを読む、のいずれかです。それ以外のクラスは `main` の前に初期化します。
そのクラスの初期化は、最初の使用時に行った場合と区別できないからです。ソースパスにある
ライブラリのインターフェースは、プログラムから届くコードがその static フィールドを読まず
static メソッドも呼ばない場合、それを実装するクラスと一緒には初期化されません。その
インターフェースの初期化子は実行されません。また、そのようなライブラリのコードにある
`new` は、コンストラクタの引数を評価した後にクラスを初期化します。JDK は引数を評価する
前に初期化します。

```java
class Config {
    static int level = 1;
}

class Table {
    static final int[] SQUARES = new int[4];

    static {
        for (int i = 0; i < SQUARES.length; i++) {
            SQUARES[i] = i * i;
        }
    }
}

class Report {
    static final int LEVEL = Config.level;

    static {
        IO.println("Report is initialized");
    }
}

void main() {
    IO.println("main starts");
    Config.level = 3;
    IO.println(Table.SQUARES[3] + " " + Report.LEVEL);
}
```

```
main starts
Report is initialized
9 3
```

static 初期化の中で、またはそこから呼ばれたコードの中で投げられた例外は、言語仕様のとおりに
初期化を終わらせます。その例外は `ExceptionInInitializerError` の原因になり、`Error` はそのまま
届き、以後そのクラスを使うたびに `NoClassDefFoundError` が投げられます。その原因は初期化を
終わらせたものを示します。配列の範囲外の添字のように static 初期化の中で起きた実行時エラーも
同じ扱いですが、そうしたエラーを捕捉する `catch` 節を持たずスレッドも開始しないプログラムには
違いが 1 つあります。`return` や例外で途中で終わる `finally` がそのエラーに取って代わると、
以後そのクラスの使用で投げられる `NoClassDefFoundError` は原因を持ちません。`main` の前に
行われる初期化の中で起きた実行時エラーは、`main` が始まる前に、そのエラーのまま発生します。
自分の static 初期化子を持たないクラスは、初期化の状態も自分では持ちません。その上にある
クラスかインターフェースの初期化が失敗したあとでそのクラスを使うと、失敗したクラスか
インターフェースの `NoClassDefFoundError` が投げられます。JDK のエラーは使ったクラスの名前を
示します。

```java
class Table {
    static final int[] CELLS = new int[2];

    static {
        IO.println("filling");
        CELLS[2] = 1;
    }
}

int size() {
    try {
        return Table.CELLS.length;
    } finally {
        return -1;
    }
}

void main() {
    IO.println(size());
    IO.println(Table.CELLS.length);
}
```

```console
$ rontolisp Cells.java
filling
-1
Exception in thread "main" java.lang.NoClassDefFoundError: Could not initialize class Cells$Table
  at Cells.java:20 in Cells.main()
```

JDK の報告はこの後に `Caused by: java.lang.ExceptionInInitializerError: Exception
java.lang.ArrayIndexOutOfBoundsException: Index 2 out of bounds for length 2 [in thread
"main"]` と続きます。

**実行時の例外のメッセージのうち 2 つが異なります。** 実行時のエラーは言語仕様が定める例外で、
`catch` はその例外のクラスとして捕捉します。`null` を通したメンバー・要素・長さの読み出し、
`null` のボックスのアンボクシング、`null` に対する `switch` は `NullPointerException`、
0 による整数の除算は `ArithmeticException`、配列・文字列・`StringBuilder` の範囲外の添字は
`ArrayIndexOutOfBoundsException` または `StringIndexOutOfBoundsException`、負の長さの配列は
`NegativeArraySizeException`、引数と変換が合わない `String.format` は
`IllegalFormatException` です。メッセージは JDK のものと同じですが、2 つだけ異なります。
実行時に起きる `NullPointerException` はメッセージを持ちません。JDK のメッセージは `null`
だった式を名前で説明し、その名前はクラスのコンパイル方法によって変わるためです。
`ClassCastException` のメッセージは 2 つのクラスを示し、JDK が加えるモジュールとクラス
ローダーの説明を含みません。ラムダ（JDK は実行時にクラス名を付けます）についてのものと、型引数を
信頼する箇所（上記）で使われた値についてのものは、メッセージを持ちません。スタックオーバーフローは、プログラムが捕捉できる `StackOverflowError` になりません。

**捕捉されなかった例外は、スタックトレースなしで報告されます。** 標準エラー出力には、JDK が
書く内容からフレームの行を除いたものを書きます。`Exception in thread "main"` と例外の
`toString()`、続いてその例外が抑制した例外と原因です。そのあと終了ステータス 1 で終了します。
フレームの代わりに、原因の行のあとに 1 行だけ書きます。例外が発生した文のファイルと行、
その文が書かれているメソッドです。ファイルは単純な名前(ディレクトリなし)で示します。
JDK のスタックトレースがクラスのソースファイルを示すのと同じです。インタプリタと JVM 出力は
この行を書きます。`.wasm` 出力は
[`--report-locations`](../compiling/wasm.md#uncaught-condition-locations---report-locations)
を付けてコンパイルしたときに書きます。`printStackTrace()` は、この 1 行を除いた同じ行を、標準エラー出力か、
渡された `PrintStream` または `PrintWriter` に書きます。
これらの行はすべてそろってから書くので、そのために呼ばれた `toString()` が書くものはこれらの行より
先に出ます。JDK は行ができるたびに書きます。
例外はフレームを保持しません。`getStackTrace()` は、`setStackTrace` のあとも空の配列を
返し、スレッドのものも同じです。テストの実行（[Java のプログラムをテストする](testing.md)）
では、その例外を作ったテスト自身のフレームを 1 つ返します。AssertJ をソースから読むテストの
実行では、スレッドの `getStackTrace()` は `Thread.getStackTrace` のフレームを 6 つ返し、ソフト
アサーションを使うテストの実行では、AssertJ が装飾した失敗は `setStackTrace` で与えられた
フレームを返します。`StackWalker` がたどるフレームは
1 つだけです。プログラムを起動した `main` のフレームで、その `main` を実行しているスレッドで、
`main` が呼ばれたあとに限ります。返すのは、`main` を宣言するクラスの名前、メソッドの名前、
`RETAIN_CLASS_REFERENCE` を指定して作ったウォーカーにはそのクラスです。ファイル名、行番号、
バイトコードの位置は返しません。ほかのスレッド、テストの実行、`main` で起動しないプログラムでは
フレームを 1 つもたどりません。[モック](testing.md#mockito)のあるテストの実行では、ウォーカーを
呼び出したコードのフレームと、テスト自身のフレームをたどります。テストのコードが動いていない
ときは、テスト自身のフレームの代わりに、テストを実行する側のフレームをたどります。ライブラリは
この方法でプログラムの開始クラスを見つけます（Spring Boot の `SpringApplication`）。

```java
public class Uncaught {
    static void check(int balance, int amount) {
        if (amount > balance) {
            throw new IllegalStateException("insufficient funds: " + (amount - balance));
        }
    }

    static void withdraw(int balance, int amount) {
        try {
            check(balance, amount);
        } catch (IllegalStateException e) {
            throw new RuntimeException("withdrawal refused", e);
        }
    }

    public static void main(String[] args) {
        withdraw(70, 100);
    }
}
```

```console
$ rontolisp Uncaught.java
Exception in thread "main" java.lang.RuntimeException: withdrawal refused
Caused by: java.lang.IllegalStateException: insufficient funds: 30
  at Uncaught.java:12 in Uncaught.withdraw(int,int)
```

**コンパイラが報告するエラーの一部は報告されません。** そのようなプログラムは実行されます。
`protected` のフィールドには、そのクラスのサブクラスならどこからでもアクセスできます（JDK の
クラスのフィールドにはどのクラスからでも）。言語仕様では、インスタンスフィールドにはサブクラス
自身の型の参照を通してだけアクセスできます。`protected` のコンストラクタには、サブクラスから
`new` でアクセスできます。言語仕様では `super(..)` を通してだけアクセスできます。それより前に書いた
パターンに支配される `case` ラベルもエラーにならず、その本体は実行されません。コンパイラが表示する警告のうち、
表示するのは呼び出し、変換、キャスト、可変長引数の
[unchecked の警告](index.md#unchecked-warnings)と、到達しない `catch` 節の警告だけです。

**レコードパターンの中でアクセサが例外をスローすると**、その例外がそのまま伝わります。JDK は
`MatchException` で包みます。レコードが宣言したアクセサは、パターンを調べる `case` ごとに 1 回呼び出されます。
JDK は、先頭が同じ複数の `case` に対して 1 回しか呼び出さないことがあります。

**レコードの `hashCode`** は、コンポーネントを宣言順に `31 * h + hash` で畳み込んだ値です。
言語仕様はこの値を定めていません。`Locale` の `hashCode` は独自の値です。JDK も独自の値を返します。

**`hashCode` も `toString` も宣言していないオブジェクトの `hashCode` と `toString`** は、
rontolisp が割り当てる識別番号と、`Name@` にその番号の 16 進表記を続けた文字列です。
このようなオブジェクト（列挙型の定数を含みます）をキーにした `HashMap` は、JDK と異なる順序で
キーをたどります。JDK でも、この順序は実行のたびに変わります。

**`HashMap` の順序が JDK と異なる場合が 2 つあります。** バケットが 64 個以上の表で、ハッシュ
コードが 1 つのバケットに集まるキーが 8 個を超えると、それらのキーは追加した順にたどられます。
桁数の少ない `Float` のキー（`0.0`、`0.5`、`1.0` など。ハッシュコードが上位ビットでしか
違いません）は 25 個から、桁数の少ない `Double` のキーは 64 個からこの状態になります。`hashCode` が取る値の少ないクラスのキーも同様です。
文字列と整数のキーはこの状態になりません。
`Set.of` と `Map.of` の順序は 1 つに決まっています。JDK は起動のたびに別の順序を選びます。

**コレクタが参照をクリアすることはありません。** `WeakReference`、`SoftReference`、
`PhantomReference` は、プログラムが `clear()` か `enqueue()` を呼ぶまで対象のオブジェクトを保持します。
参照を `ReferenceQueue` に入れるのは `enqueue()` だけで、`WeakHashMap` は削除されるまでキーを保持し、
`Cleaner` のアクションは `clean()` を呼んだところで実行されます。どのターゲットでも同じです。仕様は、
回収できるものをコレクタが保持し続けることを許しています。何も回収しないコレクタ
（`-XX:+UseEpsilonGC`）で起動した JDK も同じ答えを返します。`System.gc()` の後に参照を読む
プログラムや、キーを手放した後にマップの大きさを読むプログラムは、JDK の既定のコレクタがクリアした
ものが残っているのを見ます。プログラムが手放すオブジェクトをキーにしたキャッシュは、キーの数だけ
大きくなります。`WeakHashMap` の null キーは最初にたどられます。JDK では、その位置は実行のたびに
変わります。

**ライブラリのコンパレータに渡る組は JDK と異なることがあります。** プログラム自身のソースに、表示や
計数や代入をするコンパレータ、または順序にならない答えを返すコンパレータ（`a > b ? 1 : -1`、
`(int) (a - b)`）があれば、すべてのソートと `TreeMap` と `TreeSet` が JDK と同じ組を同じ順に比べ、
ソートは JDK が拒むものを拒みます（`Comparison method violates its general contract!`）。プログラムが
`Comparator.comparing` などに渡す関数も、その場に書いたものでも、先に変数に入れたものでも、この
コンパレータに含まれます。それ以外の
プログラムでは、32 要素以上のソートは rontolisp 独自のマージソートであり（wasm が 5〜13 KB
小さくなります）、範囲のビュー（`subMap`、`headMap`、`tailMap`、`subSet` など）の `size()` は呼ぶたびに
範囲の端を比べます。このとき順序は JDK と同じですが、比べる組は異なります。違いが見えるのは、数える
コンパレータがライブラリのものである場合と、桁あふれする `a - b` が残す順序です。

**マップのビューは呼ぶたびに作られます。** `keySet()`、`values()`、`entrySet()`、`descendingMap()` は
新しいビューを返します。JDK のマップは毎回同じオブジェクトを返します。そのため
`m.values().equals(m.values())` は `false` です。

**変更できないコレクションの答えのいくつかは JDK と異なります。** 要素が 1 個か 2 個の
`List.of` のリストは、範囲外の添字を `ArrayIndexOutOfBoundsException: Index 2 out of bounds for
length 2` で拒みます。JDK は `IndexOutOfBoundsException: Index: 2 Size: 2` です。`Map.of` のマップの
ビューは、何も変えない変更も拒みます。`Collections.unmodifiableSet` と `unmodifiableCollection` の
イテレータ、`unmodifiableMap` のビューのイテレータは、削除をメッセージ `remove` で拒みます。JDK では
メッセージがありません。`List.of()`、`Set.of()`、`Map.of()` は JDK と同じくそれぞれ 1 つの
オブジェクトを返します。空の配列の `List.of`、`Map.ofEntries()`、空のコレクションの `copyOf`、
空のストリームの `toList()` と `toUnmodifiableList()` が作るリストは、呼ぶたびに新しい
オブジェクトです。
`AbstractList` 系のリストのイテレータが末尾を越えると `NoSuchElementException` を投げ、その原因は
空です。JDK ではリストの `IndexOutOfBoundsException` が原因になります。

**リストの一部（`subList`）とリストのイテレータは、背後で行われた変更を JDK と同じように拒みます。**
`AbstractList.modCount` という変更回数を使います。`ArrayList`、`LinkedList`、`Vector` はこれを
更新し、`AbstractList` を継承するプログラムのクラスは、拒んでほしいときに自分で更新します。
リストが別の経路で変更された一部は、そのメンバーで `ConcurrentModificationException` を
投げます。背後で変更されたリストのイテレータも同じです。
`LinkedList` の一部やプログラムのリストの一部は、答えが JDK と異なる点があります。変更された
一部の `subList` は、JDK なら部分リストを作れるところで拒みます。そのような一部のイテレータは、
末尾を越えた `next()` で `ConcurrentModificationException` を投げます。JDK は
`NoSuchElementException` です。`LinkedList` の一部のイテレータは `next()` 前の `remove()` で
`IllegalStateException` を投げます。JDK は `ConcurrentModificationException` です。
一部のクラスは `java.util.AbstractList$SubList` です。JDK の `ArrayList` の一部は
`java.util.ArrayList$SubList` です。`CopyOnWriteArrayList` の一部は、JDK と同じく作られた
ときの配列と比べて背後の変更を拒み、そのイテレータは手元にあった配列を歩きます。

**関数が、渡された先のコレクションを変更しても、JDK と同じ箇所で拒むとは限りません。**
`HashMap` と `LinkedHashMap` の `forEach` と `replaceAll` は、次のエントリに進むところで
`ConcurrentModificationException` を投げます。JDK は最後のエントリまで進んでから投げます。
`Hashtable` の `compute`、`computeIfAbsent`、`computeIfPresent`、`merge` と、`IdentityHashMap` の
イテレータは、このような変更に気づきません。`ConcurrentLinkedQueue`、`ConcurrentLinkedDeque`、
リンクされたブロッキングキューの `addAll` は、`null` を拒む前の要素を追加します。JDK は 1 つも
追加しません。

**`Math` の関数は `StrictMath` の関数です。** そのため、結果はどのバックエンドとプロセッサでも
同じです。JDK の `Math.sin`、`Math.exp` などは、最後の桁がこれと異なることがあります。

**NaN はペイロードを持ちません。** NaN はすべて 1 つの値です。`floatToRawIntBits` と
`doubleToRawLongBits` は `floatToIntBits` と `doubleToLongBits` と同じビットを返し、
`intBitsToFloat` と `longBitsToDouble` はどの NaN のビットからもその NaN を返します。

**正規表現は UTF-16 の単位ではなく文字を数えます。** `java.util.regex` と、パターンを取る
`String` のメンバーは、`Pattern` のドキュメントを基に本プロジェクトで書いたエンジンの上で
動きます。マッチの `start` と `end` は入力の文字数で数えます（ここでの `length` と `charAt` と
同じです）。JDK の `find` がサロゲートペアの間に入る場合は、マッチが異なります。`CANON_EQ` の
下の文字クラスとプロパティ、および `\N{name}` は、パターンのコンパイル時にエラーになります。
`Pattern` にあるのは `compile`、`matches`、`quote`、`matcher`、`split`、`pattern`、`flags`、
`asPredicate`、`asMatchPredicate`、`namedGroups` とフラグの定数です。`Matcher` にあるのは `find`、`lookingAt`、
`matches`、`group`、`start`、`end`、`groupCount`、`hasMatch`、`reset`、`region`、`regionStart`、
`regionEnd`、アンカー境界と透過境界の設定、`hitEnd`、`requireEnd`、文字列または関数を取る
`replaceAll` と `replaceFirst`、`appendReplacement`、`appendTail`、`toMatchResult`、`usePattern`、
`namedGroups`、`quoteReplacement`、`results`、`splitAsStream` です。
透過境界のリージョンで `lookingAt` または `matches` を呼んだあと、後読みがリージョンより前を
読んでいると、JDK の `start()` は 0 を返します。ここではリージョンの開始位置を返します。
文字列を取る `replaceAll` と `replaceFirst` は、マッチャーをリセットした状態で返ります。JDK では、
マッチャーは最後の検索が終わった位置に残ります。`usePattern` のあとの `toMatchResult()` は、どの
グループもマッチに加わっていない結果を返します。JDK は例外を投げます。

**`Scanner` が数値を読んだあとのマッチはトークンだけです。** `nextInt` から `nextBigDecimal` まで
と、それぞれの `hasNext` のあとの `match()` にはグループがありません。JDK のマッチには、JDK
自身の数値のパターンのグループがあります。`match()` と `toString()` の位置は、スキャナーが保持
する入力の先頭から数えます。`String` ならそのテキスト全体です。JDK は最初の 1024 文字を過ぎると
自身のバッファーの先頭から数えます。`Readable` には読み込みのたびに 1024 文字の空の
`CharBuffer` を渡します。JDK はスキャナー自身のバッファーを、まだ保持している文字の後ろに
位置を置いて渡します。2 回目以降の読み込みでも 1024 文字を求めます。JDK はバッファーの空きの分を
求めます。そのため、先頭 1024 文字より後ろに文字にならないバイトがある `File` の `Scanner` では、
それより前のトークンを JDK とは異なる読み込みの区切りまで返します。

**書式は JDK が拒否するものを拒否します。いくつかは言葉が違います。** JDK と同じく、何かを書く前に
制御文字列全体を読みます。制御文字列が定数、定数と `int` の連結（`"%" + width + "d"`）、定数と、プログラムが
テキストに `%` を入れない値との連結（`"  ".repeat(depth) + "%s"`）、少数の定数のいずれか
（定数どうしの選択、またはプログラム全体が引数、フィールド、ローカル変数、メソッドの戻り値に与える定数）で
あるとき、コンパイラは書式を変換ごとに書きます。したがって、渡された制御文字列と引数をそのまま書式に渡す
メソッドとコンストラクタ（`log(String control, Object... args)`）の書式も、プログラムのすべての呼び出しが定数を
渡すなら、変換ごとに書きます。それ以外の制御文字列では、
`IllegalFormatConversionException` は、プログラムのクラスのオブジェクト、配列、ラムダを `an object`
と示します。JDK はそのクラスを示します。引数で拒否された書式の出力（`PrintStream` と `PrintWriter` の
`printf` と `format`）は何も書いていません。JDK はその引数より前のテキストを書いています。ただし
`System.out.printf` と `System.err.printf` は、コンパイラが書式を変換ごとに書くとき、そのテキストを
書いています。`Formatter` は
JDK と同じくそのテキストを追記しています。変換ごとに書いた書式は、`final` のクラスで宣言された引数のクラスを
示し、それ以外は `an object` と示します。書式が送出するこの例外の `getArgumentClass()` は `null` です。
定数の制御文字列を変換ごとに書かないとき、`MissingFormatArgumentException` は、指定子を制御文字列に書かれたとおりに
示すことがあります。JDK はフラグを JDK 自身の順序に並べ、添字をその後に置いて示します。幅は
テキストのコードポイントを数えます。JDK は UTF-16 の単位を数えます。変換した引数はパディングを含めて
1 つのテキストとして追記します。JDK はパディングを 1 文字ずつ追記します。`long` と `Date` の `%tZ` と `%tc` は、
`Date.toString()` と同じ方法でゾーンを書きます。プログラムが使うライブラリだけが `Object` として書式に渡す
`Calendar` は `IllegalFormatConversionException` になります。デフォルトのロケールは、プログラムが設定する
まで `Locale.US` です。ロケールなしの `String.format` に渡した `Formattable` が自分自身を書き込む `Formatter` のロケールもこれです
（[それ以外のロケール](#a-locale-of-any-language)）。

**`MessageFormat` の書式型は `number`、`choice`、`date`、`time` だけです。** ほかの型
（`{0,list}`、`{0,dtf_date}` と `java.time` の形式）とスタイル `compact_short`、`compact_long` を
指定したパターンは、読んだ時点で名前を示す `UnsupportedOperationException` になります。`parse` と
`parseObject` も同じです。型を指定したパターンを読めるのは、プログラムが渡せる場合です。
プログラムの呼び出しが `MessageFormat` に渡すパターン、`Logger.log` か `logp` にパラメータとともに
渡すメッセージ、そしてプログラムが `LogRecord` にパラメータを渡すなら、すべてのメッセージです。
そうした呼び出しが渡さないパターン（JUnit のテストの名前、リフレクションで渡すもの）は同じように
拒否します。実行時に計算したパターンの `date` と `time` も、プログラムのどこかが `Date` を
オブジェクトとして渡す（メッセージの引数、`Object[]` やコレクションの要素にする）のでなければ、
同じように拒否します。リフレクションだけが渡す `Date` は、型のない引数では `toString` の結果に
なります。JDK は日付と時刻を書きます。`applyPattern` が拒否したパターンは書式を変えません。JDK では
前後 2 つのパターンが混ざった状態が残ります。

**2^63 以上の `Double` は、読み戻すと同じ値になる最短の桁で書きます。** `DecimalFormat`、
`NumberFormat`、`MessageFormat` に共通です。JDK は別の桁を書くことがあり、`1e23` はここでは
`100,000,000,000,000,000,000,000`、JDK では `99,999,999,999,999,990,000,000` です。

**`DecimalFormat` は寛容な読み取りだけを持ちます。** `setStrict(true)` は設定として残り、
厳密な書式の `parse` は名前を示して拒否します。`getCurrency`、`setCurrency`、
`NumberFormat.getCompactNumberInstance`、`formatToCharacterIterator` はありません。`DecimalFormatSymbols.setInternationalCurrencySymbol` に `USD`、`GBP`、`CAD`、
`XXX` 以外の大文字 3 文字のコードを渡すと名前を示して拒否します。JDK はそのコードの通貨を
設定します。`getAvailableLocales` はライブラリが書く 5 つのロケールを返します。
`DecimalFormatSymbols.hashCode` は rontolisp 独自の値です。JDK の値は記号が持つ `Currency`
の同一性に従い、実行のたびに変わります。

**`BigInteger` の素数判定は 1 つの判定法で決まります。** `isProbablePrime` と
`nextProbablePrime` は Baillie-PSW 判定法を使います。この判定法を通る合成数は知られて
いません。0 より大きい確実性の値はどれも同じ結果になります。JDK はランダムな基数で判定し、
確実性が低いと合成数を素数と答えることがあります（確実性 1 の `25`）。ここでは答えません。
`BigInteger.probablePrime` と、確実性と `Random` を取るコンストラクタは、rontolisp 独自の
規則で素数を探します。`Random` のバイトからビット長の数を作り、奇数にして最上位ビットを立て、
判定を通るまで繰り返します。JDK と同じく、返す数はそのビット長を持つ素数で、同じ seed の
`Random` からは同じ数を返します。どの数を返すかは JDK と異なり、`Random` が受ける呼び出し
（`nextBytes` だけ）も異なります。確実性は結果を変えません。JDK は確実性が 0 以下だと合成数を
返すことがあります。ビット長が 2 未満または 2^30 以上なら JDK と同じ文言で拒否します。
`Random` が `null` のときの例外の文言は `nextBytes` を名指しします。JDK は 95 ビット未満で
`nextInt` を名指しします。

**プログラムが持つ tz データベースの地域は、プログラムが名前を書いたものだけです。** オフセットが
変わらないゾーンは、どのプログラムでも使えます。オフセット（`+09:00`、`Z`）、`UTC`、`GMT`、
`UT` とそれにオフセットを付けたもの（`UTC+09:00`）、tz データベースの固定ゾーン
（`Etc/GMT+5`、`Etc/UTC`、`Zulu`）です。`Europe/Paris` のようにオフセットが変わる地域は、
規則ごとコンパイル結果に埋め込みます。埋め込むのは、プログラムが名前を書いた地域だけです。
`ZoneId.of("Europe/Paris")` のように名前が定数なら、その地域 1 つを埋め込みます。
`ZoneId.of("ECT", ZoneId.SHORT_IDS)` と `ZoneRulesProvider.getRules("Europe/Paris", false)`
も同じです。static または private のメソッドが代入せずに `ZoneId.of` に渡す引数は、その
メソッドのすべての呼び出しが渡す定数の地域を埋め込みます（`static ZoneId zone(String id)
{ return ZoneId.of(id); }` の `zone("Europe/Paris")` ならパリ）。それ以外の実行時に決まる
名前（メソッド参照を通した呼び出しを含む）を `ZoneId.of` に渡すか、`SHORT_IDS` 以外の
別名の表を `ZoneId.of` に渡すか、`getAvailableZoneIds()` を呼ぶと、すべての地域を
埋め込みます。
プログラム自身のファイルまたはソースパスのライブラリに書いた `ZonedDateTime.parse` は、
定数の文字列ならそこに名前がある地域を埋め込み（`"2026-07-01T10:15+02:00[Europe/Paris]"`
ならパリ）、実行時に決まる文字列ならすべての地域を埋め込みます。埋め込まれていない地域は未知の名前として扱います。`ZoneId.of` は
`ZoneRulesException` を投げ、`ZonedDateTime.parse` は角括弧内にその名前がある文字列を拒否
します。プログラムのどこかで `ZoneId.getAvailableZoneIds()` を 1 回呼べば、すべての地域が
入ります。`.wasm` のサイズは、最初の地域で約 57 KB、2 つ目以降は 1 つにつき数百バイト、
すべての地域ではさらに約 48 KB 増えます。規則は、rontolisp をビルドした時点の
tz データベースのもので、ホストのものではありません。データベースの更新は、更新後の
rontolisp でコンパイルし直すとプログラムに反映されます。`ZoneRulesProvider` はこの規則だけを
提供します。`registerProvider` と、プロバイダが実装するメソッドはありません。

地域を持つプログラムの `ZoneId.systemDefault()` は、ホストが示すゾーンをプログラムが知って
いればそのゾーンです。ホストが示すゾーンは、環境変数 `TZ` の名前（先頭のコロンは除きます）か、
`TZ` が未設定か空ならリンク `/etc/localtime` の指す先です。`.wasm` は、ホストが `/etc` を
許可していればリンクを読みます。それ以外では `ZoneOffset` で、呼び出した時点でホストのゾーンが
持つオフセットです。このとき `LocalDate.now()` はホストの日付になり、夏時間の有無が現在と
異なる時期の日時も現在のオフセットで読みます。`.wasm` がホストのオフセットを知る方法は
[`decode-universal-time`](../guides/clock-and-random.md) と同じで、分からなければ UTC です。

`--no-wasi` でコンパイルしたモジュールは、環境変数もファイルも読まず、グルーからゾーンを
受け取ることもないため、ホストのゾーンを知る手段がありません。既定のゾーンは `GMT` で、
ホストのゾーンが分からないときの JDK と同じです。`ZoneId.systemDefault()`、
`TimeZone.getDefault()`、`Date` が書くゾーンはどれも `GMT` になり、既定のゾーンのために地域を
持つことはありません。ほかのゾーンを使うプログラムは
`TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))` のようにソースで設定します。
このとき持つ地域はその一つだけです。

**`java.util.Date` はゾーンをオフセットで書きます。** `toString` は、ホストが UTC なら `UTC`
（`--no-wasi` のモジュールでは `GMT`）、それ以外では `GMT+09:00` のように書きます。JDK はゾーンの略称（`JST`、`EST`）を書きます。
地域の最初の規則より前のオフセットは、ホストの地方平均時です（ニューヨークの 1883 年より前は
`GMT-04:56`）。JDK はその地域の最初の標準時のオフセットを使います。JDK 1.1 から
非推奨のメンバー（`getYear`、`getHours`）は名前を挙げて拒否します。

**フォーマッターが書く語はルートと英語のロケールのものです。** 月、曜日、紀元、四半期、
午前と午後、一日の時間帯、地域化された形式（`ofLocalizedDate` とその仲間）、要求テンプレートの
パターン（`ofLocalizedPattern` とその仲間）、ゾーンの語による名前は、ルートロケール、`ENGLISH`、
`US`、`UK`、`CANADA` について JDK が書くものです（[それ以外のロケール](#a-locale-of-any-language)）。
週は、`UK` では月曜日に始まり最初の週が年の 4 日を含み、それ以外では日曜日に始まり 1 日を含みます
（`WeekFields.of`。[週はその地域のもの](#a-locale-of-any-language)です）。ロケールを指定しない `ofPattern`、地域化された形式、`ofLocalizedPattern`、
ISO の形式は、デフォルトのロケールを使います。`localizedBy` はそのロケールと ISO 暦を使います。
これらのロケールはどれも、ほかの暦、ゾーン、数字を指定しないからです。ゾーンの語による名前は、
ゾーンの ID と同じく、プログラムが持つゾーン（上記）の中から読みます。JDK がプログラムの持たない
地域として読む名前は、プログラムが持つ地域のうちその名前を書くものとして読むか、読みません。
JDK は、あるゾーンの名前を `ENGLISH` について書いたあと、同じゾーンの `UK` と `CANADA` の名前の
一部を `ENGLISH` のものとして書きます（`CANADA` で `Abidjan Daylight Saving Time` と書いていた
ものを `Abidjan Daylight Time` と書く）。ここで書く名前は、その前に JDK が書くものです。
JDK がオフセットとして書く名前（`GMT-05:00`）は、JDK が動いている時点でそのゾーンが持つオフセット
です。ここでは、ルールと同じく、rontolisp がビルドされたときの tz データベースが与えるオフセットです。
ビルドのあとに来るゾーンのオフセットの変更は、あとのビルドで名前に届きます。
これらのロケールの `DecimalStyle` はどれも標準のもので、`DecimalStyle.getAvailableLocales()`
はこの 5 つを返します。フォーマッターの文字列表現では、
`parseDefaulting` は `Default(field,value)`、`appendChronologyId` は `ChronologyId`、
`appendChronologyText` は `ChronologyText(style)` と表示されます。JDK はオブジェクトの識別子を
表示します。
`ChronoField` でないフィールド（週、四半期、ユリウス日、プログラムが書いたもの）は
読んだ順に解決します。JDK の順序は実行のたびに変わります。違いが現れるのは、文字列が曜日を
2 度（名前とロケールの週の中の番号で）与える場合と、そうしたフィールドが 2 つの日付または
2 つの時刻になる場合だけです。ISO の暦のフォーマッターが値にゾーンを見つけられないときは、
その暦が値自身の暦でない場合に暦の名前を示します。値に暦を尋ねない
（`TemporalQueries.chronology()` を使わない）プログラムでは、プログラムが書いた値は年か月を
持てば ISO の暦の値とみなします。JDK は値に尋ねます。

**`java.time` の暦は ISO だけです。** `Chronology.of` はほかの暦を知らず、
`getAvailableChronologies()` は ISO だけを返します。プログラム独自の暦は `AbstractChronology` を継承でき、日付、日時、ゾーン付き
日時、期間を JDK と同じく持ちます。`withChronology` で指定したフォーマッターは、その暦で読み書き
します。週とユリウス日もその暦で数えます。`appendChronologyId` と `appendChronologyText` は
暦の ID を書きます。JDK も ISO の暦とプログラム独自の暦についてはどのロケールでも ID を書きます。
読むのは ISO の暦だけです。JDK は持っているどの暦も読みます。JDK が語を持つほかの
5 つの暦の型（`buddhist`、`japanese`、`roc`、`islamic-umalqura` とその仲間）の暦は、紀元を数で
読み書きします。瞬間とゾーンを日付や時刻と一緒に与える文字列は瞬間の日付と時刻として読みます。
JDK はそれと異なる日付や時刻を拒否します。
フィールドから値を作れなかった文字列のメッセージは、フィールドを決まった順で並べます
（`{Year=2020, MonthOfYear=13}`）。時のない時刻の複数のフィールドが範囲外のときも、決まった
フィールドを先に拒否します。JDK ではどちらの順序も実行のたびに変わります。`ValueRange`、
`ZoneRules`、`ZoneOffsetTransition`、`ZoneOffsetTransitionRule` のハッシュコードは JDK と
異なります。`IsoChronology` と `InstantSource.system()` はオブジェクトとしてハッシュします
（JDK もクラスまたはオブジェクトの識別子から作ります）。

**`Normalizer` は JDK 25 の Unicode データを使います。** それより新しい JDK の Unicode で
追加または変更された文字も、JDK 25 と同じ結果になります。すでにその形式になっている文字列を
`normalize` に渡すと、その文字列自体を返します。JDK は内容の等しい別の文字列を返すことが
あります。

**古い 2 つのクラスは新しいクラスと同じものです。** `StringBuffer` は `StringBuilder` であり、
`getClass().getName()` も `StringBuilder` の名前を返します。そのため、原型の `Comparable` を
通して `StringBuffer` と `StringBuilder` を比べると、JDK は `ClassCastException` を投げますが、
ここでは比べた結果を返します。`Vector` は `instanceof` で `ArrayList` と判定されます。範囲外の添字は、JDK と同様にメンバーごとの文言の
`ArrayIndexOutOfBoundsException` で拒否します。負の添字は JDK では配列の容量で表現される文言
(`Index -1 out of bounds for length 10`) ですが、容量を持たないため、ここでは要素数で表現します。

**標準ストリームはホストのストリームです。** バイトはそのまま読み書きし、文字は UTF-8 で出力
します。`System.in` から複数のバイトを読むと、最初の 1 バイトを待ち、その時点で読めるバイトまでを
返します。`.wasm` は読めるバイトの有無をホストに問い合わせられないため、次の改行まで読みます。
`System.out` と `System.err` には `close()` の後も出力できます。`main` が捕まえなかった例外は、
`System.setErr` に何を渡していても、ホストの標準エラー出力に書きます。閉じた `System.in` は入力の
終わりにあるので、その上に作り直した `Scanner` にはトークンがありません。JDK でも同じ結果ですが、
JDK では読み込みが `IOException` を投げます。

**`GZIPInputStream` は、後続のメンバーの有無を必ず確かめます。** メンバーの後ろを、下のストリームが
終わるか、失敗するか、ヘッダーでないバイト列を返すまで読みます。そのため、`cat a.gz b.gz` の出力は
どのターゲットでも最後まで読めます。JDK は下のストリームの `available()` を調べ、それが 0 で、手元に
ある後続のバイトが 19 未満なら、後続のメンバーを読まずに終わります。その代わり、ソケットのように、
メンバーの後も開いたまま何も送らないストリームを待ちません。コンストラクタはバッファ 1 つ分を読み、
`inf` はヘッダーとトレーラーを含む全メンバーのバイト数を数えます。また、展開する 2 つのストリームは、
チェックサムの誤りを `read` のたびに報告します。JDK では、zlib のストリームの 2 回目の `read` は入力が
途中で終わったと報告します。

**`PrintStream` のメンバーは、ほかのメンバーを呼ばずに書きます。** `PrintStream` を継承して
`print(String)` をオーバーライドしたクラスでは、そのメソッドは `print(String)` の呼び出しでだけ
動きます。JDK では `println`、`append`、`printf` も `print(String)` を呼びます。スタックトレースは、
JDK では 1 行ごとに `println` を呼びますが、ここでは全体を 1 回の `println` で書きます。

**文字セットは 6 つです。** デフォルトの `UTF-8` と、`ISO-8859-1`、`US-ASCII`、`UTF-16`、
`UTF-16BE`、`UTF-16LE` です。それ以外の名前は `UnsupportedEncodingException` または
`UnsupportedCharsetException` になります。UTF-8 または UTF-16 として不正なバイト列は U+FFFD に
デコードします。U+FFFD の個数は JDK 25 と同じです。`UTF-16` の `PrintStream` の `charset()` は、
最初の出力のあと、同じ名前の別のオブジェクトを返します。

**アノテーションは JDK と同じように読みます。** `@Retention(RetentionPolicy.RUNTIME)` を付けて
宣言したアノテーション型のアノテーションで、プログラムまたはソースパスにあるライブラリのクラス、
フィールド、メソッド、コンストラクタ、引数、レコードのコンポーネント、列挙定数、パッケージ
（プログラムのソースツリーにある `package-info.java`）に書かれたものは、`getAnnotation`、
`getAnnotations`、`getDeclaredAnnotations`、`getAnnotationsByType` などで読めます。読めるのは、
型の `@Target` がその種類の宣言を挙げているか、`@Target` がない場合です。`@Repeatable` な型を
繰り返したアノテーションはコンテナー型のアノテーション 1 つになり、クラスは上位クラスが持つ
`@Inherited` な型のアノテーションを自分のものより前に持ちます。JDK のクラスとそのメンバーは
JDK 25 と同じアノテーションを持ちます（`Runnable` の `@FunctionalInterface`、
`new Integer(int)` の `@Deprecated(since="9")`、JDK 自身の `@jdk.internal.ValueBased` など）。
要素は書かれた値または型の既定値を返し、配列は毎回新しい配列です。`equals` と `hashCode` は
`Annotation` が定める値を返し、`toString` は JDK と同じ文字列を返します。要素の順序も JDK と同じで、
既定値を持つ要素が先に並びます。ただし、既定値を持つ要素のうちハッシュマップの同じバケットに入る
2 つは宣言した順に並び、JDK では VM の持つ順序になります。読み出すたびに新しいオブジェクトを
返し、JDK のように毎回同じオブジェクトを返すことはしません。プログラム自身のコードがアノテーションを
読まず、一覧も取らない場合（Servlet コンテナーがサーブレットを見つけるときのように、ライブラリが
自分のためにアノテーションを読む場合）には、アノテーションの `equals` と `hashCode` は
オブジェクト自体を比べ、`toString` は実行時に拒否されます。型の `@Target` が許さない場所に
書かれたアノテーションは、javac と同じ文言で拒否します。

**宣言のジェネリックな型は、宣言に書かれたとおりです。** `getGenericSuperclass`、
`getGenericInterfaces`、`getTypeParameters`、`getGenericReturnType`、
`getGenericParameterTypes`、`getGenericExceptionTypes`、`getGenericType`、`toGenericString` は、
プログラムのクラス、到達可能性メタデータが宣言するライブラリのクラス、JDK のクラス（JDK 25 と同じ。
クラス自身の分と、メンバーを答えるクラスではメンバーの分）について、宣言が名指す型を返します。
それ以外のライブラリのクラスは、`native-image` がメタデータなしで答えるのと同じく、クラス自身の
型パラメータ、スーパークラス、インターフェースを返します。`Class.toGenericString()` は `sealed` と
`non-sealed` を書きません（シールされているかどうかは `isSealed()` が返します）。
JDK のパッケージにあるこのサブセット独自のクラスのうち JDK の公開クラスでないもの（`List.of(..)` が
作るもの、マップの `values()` など）と、インターフェースのラムダ式のクラスには、ジェネリックな型の
情報がありません。`getGenericSuperclass` と `getGenericInterfaces` は `getSuperclass` と
`getInterfaces` と同じクラスを返し、`getTypeParameters` は空の配列を返します（JDK は、そこにある
JDK 自身のクラスの宣言を返します）。JDK が型パラメータ付きで宣言する `Class`、`Constructor`、
`TypeVariable` は、到達可能性メタデータが名前を挙げているか、呼び出しのクラスオブジェクトの型から
クラスが決まれば（`Class.class.getTypeParameters()`）自身のシグネチャを返し、そうでなければ
実行時に拒否されます（`UnsupportedOperationException`）。
`ParameterizedType`、`TypeVariable`、`WildcardType`、`GenericArrayType` の文字列、等価性、
ハッシュ値は JDK と同じで、ジェネリックな型でなければクラスオブジェクトを返します。javac が
ジェネリックなシグネチャを残す内部クラスや列挙型のコンストラクタでは、JDK と同じように、
コンパイラが加える引数を除きます。これらの型はサブセット独自のクラスのオブジェクトで、問い合わせる
たびに新しく作ります。`getRecordComponents()` は、レコードのコンポーネントを、型、シグネチャ、
アクセサー、アノテーションとともに返します。引数（`getParameters()`）の名前は、`-parameters` を
付けない javac が残すとおりです。レコードの正規コンストラクタでは書かれた名前、それ以外は `arg`
と位置です。修飾子も javac が記録するとおりで、内部クラスの外側のインスタンス、列挙型の名前と
序数、列挙型の `valueOf` の引数に付き、javac がこれらを記録するときは、ほかの引数が `final` か
どうかも付きます。`--java-parameters` を指定すると、javac の `-parameters` が残す名前と修飾子に
なります（[パラメータの名前](index.md#parameter-names---java-parameters)）。ライブラリのクラス
では、メタデータが宣言するメンバーに限ります。

**型アノテーションは JDK と同じように読みます。** `getAnnotatedType`、`getAnnotatedReturnType`、
`getAnnotatedParameterTypes`、`getAnnotatedExceptionTypes`、`getAnnotatedReceiverType`、
`getAnnotatedSuperclass`、`getAnnotatedInterfaces`、`getAnnotatedBounds` は、宣言が名指す各型の
使用を返します。その型に書かれたアノテーションのうち、保持ポリシーが実行時で `@Target` が
`TYPE_USE` を挙げるものを持ちます（JLS 9.7.4）。型はジェネリックな型に応じて
`AnnotatedParameterizedType`、`AnnotatedTypeVariable`、`AnnotatedWildcardType`、
`AnnotatedArrayType`、`AnnotatedType` のいずれかで、型引数、境界、要素型、メンバー型を囲む型の使用を
持ちます。文字列と等価性は JDK と同じで、問い合わせるたびに新しいオブジェクトを返します。型変数は
その宣言に書かれたアノテーションを持ちます。JDK のクラスには型アノテーションがありません。
ジェネリックなクラスのメンバー型を raw なクラス経由で書いた場合（`Outer<T>` の中の
`Outer.Inner`）、JDK は raw なクラスを返しますが、サブセットはジェネリックな型と同じく
パラメーター化された型を返します。

**プログラムが計算した名前でクラスを見つけられるのは、索引に載っているクラスと、到達可能性
メタデータが宣言するクラスだけです。** どのターゲットにも、探す先のクラスファイルがないためです。
実行時に計算した名前に対する `Class.forName` は、アノテーション付きクラスの索引に載っているクラスと、
GraalVM の到達可能性メタデータが宣言するクラス
（[到達可能性メタデータによるリフレクション](index.md#reflection-from-reachability-metadata)）を
見つけ、それ以外の名前では GraalVM の `native-image` と同じく `ClassNotFoundException` になります。
定数の名前に対しては、その名前のクラスを見つけます。static または private のメソッドが定数の名前を
そのまま `Class.forName` に渡す場合も同じです。索引は、プログラムがクラスローダーに定数の名前
`META-INF/annotations/<アノテーション型のバイナリ名>` で問い合わせるリソースです。rontolisp は、
その名前のファイルがあればそれに加えて、プログラムのソースツリーのクラスを載せた索引を 1 つと、
ソースパスのルートごとの索引を 1 つずつ答えます。1 行に 1 つのバイナリ名です。載るのは、
そこにあってそのアノテーションが付いたクラスのすべてで、コンパイル時に読みます。プログラムが
名前を挙げていないファイルのクラスも含みます。これにより、ライブラリは JDK の上で動かすのと
同じコードでアノテーション付きのクラスを見つけられます。JDK の上ではクラスパスを読みます
（[Servlet アプリケーション](servlet.md#annotations)）。このサブセットにないシステムプロパティ
（`java.class.path`）は `null` です。ライブラリが `if (System.getProperty(..) != null)` の中で
行う処理はコンパイルしません。`System.getProperties()` は `getProperty` が答えるプロパティを
保持し、何度呼んでも同じオブジェクトを返します。`System.setProperty` か `clearProperty` を呼ぶ
プログラムは、JDK と同じく、すべてのプロパティをそのオブジェクトから読みます（`getProperty`、
`Boolean.getBoolean`、`Integer.getInteger`、`Long.getLong`）。そのプログラムが設定しうるキーには
コンパイル時に答えません。定数で設定するキーがそれに当たり、実行時に決まる名前で設定する
プログラムではすべてのキーが当たります。どちらも呼ばないプログラムでは、そのオブジェクトに
設定したプロパティを `getProperty` は返しません。JDK の `getProperty` はそのオブジェクトを
読みます。定数で読む `user.dir` は、プログラムが何を設定しても答えが変わりません。ホストの
作業ディレクトリを返します。
`System.console()` はどのターゲットでも `null` です。JDK も標準入力が端末でないときは `null` を
返します。`System.getProperties()` は `org.graalvm.nativeimage.imagecode` を持ちません。

**クラスオブジェクトはクラスが何であるかを答え、プログラムのクラスと JDK のクラスのメンバーを
返します。** `Class` は、名前、修飾子、スーパークラス、宣言するインターフェース、値がインスタンスか
どうかの検査、キャスト、列挙型の定数、メンバーを返します。プログラムのクラスが宣言するメンバー
（`getDeclaredMethods`、`getDeclaredFields`、`getDeclaredConstructors`）は、クラスのソースが宣言する
ものと、言語があわせて宣言するもの（列挙型の `values` と `valueOf`、定数の名前と序数を先頭に取る
列挙型のコンストラクタ、レコードのアクセサー、`toString`、`hashCode`、`equals`、正準コンストラクタ、
デフォルトコンストラクタ、外側のインスタンスを先頭に取る内部クラスのコンストラクタ）です。それぞれ
JDK と同じ型、修飾子、文字列表現を返します。JDK の順序は JDK 独自のものであり、JDK の配列には
コンパイラーが追加するメンバー（ラムダ式の本体、ブリッジ、列挙型の `$values`）も含まれます。JDK が
プログラムのクラスのブリッジを並べるところで、`getMethods` はブリッジが表すメソッドを並べます。
ローカルクラスと匿名クラスのコンストラクタは、読み取るローカル変数を並べません。名前と型での検索、
呼び出し（`invoke`、`newInstance`）、フィールドの `get`、`set`、型ごとの読み書きは JDK と同じです。
呼び出しは動的に振り分けられ、引数はそれぞれボックス化を解いて仮引数の型へ拡大し、答えはボックス化
します。オブジェクトが `null` か別のクラスのものであるとき、引数の数や型が合わないとき、final の
フィールドのとき、呼び出し元のクラスがそのメンバーを使えず `setAccessible(true)` もしていないときは、
JDK と同じ例外と文言で拒否されます。別のパッケージの protected のメンバーを使えるのは、呼び出し元の
クラスがメンバーのクラスの下にあり、使う対象のオブジェクトが呼び出し元のクラスの下にあるときです
（protected のコンストラクタは使えません）。
名前はプログラムが実行時に計算する値なので、プログラムがクラスオブジェクトを持つプログラムのクラスに
ついて、すべてのメンバーをコンパイル結果に含めます。呼び出すのは、呼び出しが届きうるものだけです
（引数を渡す呼び出しは、プログラムにそのような呼び出しがある場合）。
JDK のクラスは、JDK 25 のリフレクションが並べるとおりの公開メンバーと protected のメンバー（名前、
型、修飾子、例外、ブリッジ、`getMethods`、`getFields`、クラスの修飾子）を返します。対象は、
プログラムがクラスオブジェクトを持つクラス（クラスリテラル、値のクラス（`getClass()`）、名前で
見つけたクラス）と、プログラムがそこから上へ読むクラス（`getSuperclass`、`getInterfaces`）です。
private のメンバーとパッケージのメンバーは、どのプログラムも使えないので含めず、メンバーは名前の
順に並べます。これ以外のクラスのメンバーを、プログラムは保持しません。リフレクションで見つけた
メンバーの型としてだけ持つクラスオブジェクト、`Class` と `java.lang.reflect` のクラスのうち
到達可能性メタデータが名前を挙げず（型だけの項目があれば、`native-image` が登録した型に
答えるのと同じく、メンバーを返します）、呼び出しのクラスオブジェクトの型からも決まらないもの
（`Method.class.getMethods()` なら決まり、型が `Class<?>` の変数では決まりません）、
ソースパスにあるライブラリのクラスのうち
到達可能性メタデータが宣言しないもの、JDK のパッケージにあるこのサブセット独自のクラス
（`List.of(..)` が作るものなど）、アノテーションの要素値のクラスリテラルとしてしかプログラムの
コードが名指さないプログラムのクラス（アノテーションはそのクラスオブジェクトを返します）が
これにあたります。これらのクラスは、メタデータが登録していない
型に `native-image` が答えるのと同じように答えます（JDK はメンバーを並べ、検索にも答えます）。
クラス自身はメンバーを宣言していないものとして扱うので、`getDeclaredMethods`、
`getDeclaredFields`、`getDeclaredConstructors`、`getDeclaredClasses` は空の配列を返し、名前と型に
よる検索は `NoSuchMethodException` か `NoSuchFieldException` になります。公開メソッド
（`getMethods`、`getMethod`）は、上位のクラスのうちメンバーを返すものの公開メソッドで、`Object` の
メソッドを含みます。公開フィールド（`getFields`、`getField`）は、上位のクラスとインターフェースの
公開フィールドです。このため、クラスがオーバーライドしているメソッドは上位のクラスのメソッドとして
返り、それを呼び出すとオーバーライドした本体が動きます（`native-image` は、その名前のメソッドを
返しません）。`getMethods` と、引数を取るメソッドの検索は、クラスが宣言するインターフェースの
メソッドを含めません（`native-image` は、登録されたインターフェースの default メソッドを返します）。
引数のないメソッドの検索は、インターフェースのメソッドも見つけます。JDK ならクラス自身から答えると
コンパイラが判定できる検索は、誤った答えを返す
代わりに実行時に拒否します（`UnsupportedOperationException`）。クラスが宣言する引数なしのメソッドを
定数の名前で探す検索と、JDK のクラスが宣言する名前でメンバーを探す検索、メタデータからも呼び出しの
クラスオブジェクトからも決まらないときの `Module` の公開メソッド（4 つは `AnnotatedElement` の
もの。プログラム自身のソースが `Class<?>` に公開メソッドを問い合わせなければ `NullPointerException` に
なります）がこれにあたります。JDK の
パッケージにあるこのサブセット独自のクラスは、サブセットでの宣言に書かれた修飾子とアノテーションを
返し、JDK のものとは異なります。`List.of(..)` のクラスは `static` でアノテーションを持たず、JDK の
ものは `static final` でアノテーションを 1 つ持ちます。プログラムが `getInterfaces` を通してだけ届くインターフェースは、
プログラム自身がそのクラスオブジェクトを持たないので、宣言している名前の検索（`getDeclaredMethod(name)`、
`getDeclaredField(name)`）を拒否します。そのため、値のクラスのインターフェースをたどる
テンプレートエンジンは、そこにある default メソッドを見つけません（jmustache でリストの
`{{stream}}`）。メソッドもフィールドも宣言していない名前は `NoSuchMethodException` か
`NoSuchFieldException` になるので、`getMethod(name)` と `getField(name)` はそのインターフェースを
通り過ぎます（`Serializable`）。メソッドに名前と宣言するクラス以上を問い合わせないプログラムでは、
ライブラリのクラスの `getDeclaredMethods` はメソッドを名前で返します。`getDeclaredConstructor()` は、
ライブラリのクラスの引数のないコンストラクタを返します。メタデータが宣言する
ライブラリのクラスは、プログラムのクラスと同じようにメンバーを返し、メタデータが宣言するメンバーを
実行します。それ以外のメンバーを使うと、`native-image` と同じく実行時に拒否されます
（`UnsupportedOperationException`、リフレクションからしか使われないメンバーとして）。項目の
`typeReached` の条件は、プログラムがどこかでそのクラスに到達すれば満たされます。`native-image` は
この条件を実行時に確かめます。
JDK のクラスのメンバーがリフレクションで動くのは、メンバーが実行するものがコンパイル結果にある
ときです。プログラムが呼び出すメソッド、呼び出しが実行しうる本体がすべてプログラムにある
インスタンスメソッド、プログラムがインスタンスを作るコンストラクタ、定数、プログラムが初期化する
クラスの static フィールド、インスタンスフィールドがこれにあたります。`String.format` と
`formatted` が動くのは、コンパイラーが内容を特定できない書式文字列もプログラムが使う場合だけです。
メンバーを定数で名指す検索
（`String.class.getMethod("length")`）は、そのメンバーをプログラムに含めます。GraalVM の native
image も、こうした検索が名指すものを保持します。到達可能性メタデータの項目がメンバーを名指す場合も
同じです。ライブラリの代わりにコンパイラーが答えるメソッド（`Class.getModule`、
`ClassLoader.getResource`、`Scanner.skip(String)`、`Field.get`）が動くのは、プログラムが呼び出していても、
このどちらかが名指すときだけです。それ以外の使い方は、リフレクションからしか使われない
メンバーとして実行時に拒否されます（`UnsupportedOperationException`）。このサブセットのライブラリに
ないメンバーも同様です。`Object` の `equals`、`hashCode`、`toString` と、`Enum` の `name`、
`ordinal`、`compareTo` は、どこで見つけても動きます。そのため jmustache は、`String` の
`{{length}}`、リストの `{{size}}`、列挙型の定数の `{{name}}` を JDK と同じように見つけます。
プログラムがどこからも呼ばないメンバーを名指すテンプレート（`{{blank}}`）は、jmustache 自身の例外で
失敗します。JDK のクラスの公開されていないメンバーや、公開されていないクラスのメンバーへの
`setAccessible(true)` は、JDK と同じ文言の `InaccessibleObjectException` になります（無名モジュールの
識別子は、このサブセットが割り当てる数です）。`trySetAccessible()` は `false` を返します。
次のものも実行時に拒否されます。`Method` を通した `getClass` の呼び出し、ローカルクラスと匿名
クラスの `newInstance`、メソッドに名前と宣言するクラス以上を問い合わせないプログラムでの、
`getDeclaredMethods` が返したメソッドへのそれ以外の問い合わせ。リフレクションで書き込んだ final の
フィールドは、定数であっても、プログラムが読むところで読み直します。JDK のコンパイラーは定数を
それぞれの読み出しに埋め込みます。JDK のクラスの `getInterfaces()` は、このサブセットのクラスのインターフェースのうち
プログラムにあるものを返します。
JDK のクラスのスーパークラスは、このサブセットでの宣言に従います。
`StringBuilder.class.getSuperclass()` は `Object` です（JDK では、間に JDK 独自のクラスが
あります）。`isAssignableFrom` は、このサブセットのクラスが宣言するインターフェースで判定します
（`String` は `Comparable` であり `CharSequence` です）。`o.getClass().isArray()` は `o` が配列か
どうかを答え、ラムダ式でも答えます。1 つのインターフェースのラムダ式は、1 つのクラスを共有します
（JDK はラムダ式ごとにクラスを作ります）。このクラスの名前は、インターフェースのバイナリ名に
`$$Lambda` を付けた `Name$$Lambda` です（交差型へのキャストでは最初のインターフェースの名前を
使います）。final かつ synthetic で、スーパークラスは `Object`、そのインターフェース（交差型では
それぞれ）を実装し、クラスローダーはプログラムのものです。正準名、アノテーション、型パラメーター、
メンバークラスはありません。値として読む `getClass()` がこのクラスを返すのは、ラムダ式をその
インターフェースかその上位のインターフェースの型で読む場合と、`Object` の型で読み、かつ
プログラムがそのラムダ式のインターフェースを判別でき（`instanceof`、キャスト、デフォルト
メソッド）、そのインターフェースのクラスオブジェクト（`Name.class`、またはリフレクションで到達する
もの）を持つ場合です。名前を直接読む形（`o.getClass().getName()`）も、これらのラムダ式には
答えます。それ以外のラムダ式の `getClass()` は実行時エラーになります。ラムダ式のクラスは、
プログラムがメンバーを保持しないほかのクラスと同じく、メンバーを宣言していないものとして答えます
（JDK はラムダ式のメソッドとコンストラクターを返します）。`synchronized (Name.class)` が保持するモニターは、そのクラスの
`static synchronized` メソッドが保持するモニターであり、変数に入れたクラスオブジェクトの
モニターとは別のものです。

**クラスのメンバークラスは、後に宣言したものから順に並びます**（`getDeclaredClasses`）。JDK も、
コードがどのメンバークラスも名指さないクラスではそう並べます。JDK は、コードが名指すものを
コンパイラーが出会った順に先に並べます。JDK のクラスはメンバークラスを返さず、プログラムが
実行する位置で拒否します。`ModuleFinder.ofSystem()` が見つけるのは
`java.base` だけで、ここでは JDK のすべてのクラスがこのモジュールにあります。

**プロキシクラスは、プログラムのコンパイル時に生成されます。** インタフェースの並び一つにつき
一つのクラスで、対象は `Proxy.newProxyInstance` の呼び出しがクラスリテラルで書いた並びと、
到達可能性メタデータが宣言する並びです
（[到達可能性メタデータによるリフレクション](index.md#reflection-from-reachability-metadata)）。
呼び出しが並びを計算するプログラムでは、実行時まで保持されるアノテーションインタフェース一つだけの
並びも対象になります。条件は、プログラムかライブラリのどこかのファイルがそのアノテーションを書いて
いることです。
それ以外の並びは実行時に拒否されます（宣言すべき項目を示す `UnsupportedOperationException`）。
ただし、JDK が拒否する並び（インタフェースでないクラス、`sealed` なインタフェース、同じ
インタフェースの重複を含む並び）は、先に JDK と同じ例外で拒否されます。ローカルインタフェースを
含む並びも拒否されます（`UnsupportedOperationException`）。ソースからそのインタフェースを
名指しできないためです。ローダーには問い合わせないので、「ローダーから見えないインタフェースを
含む」という理由で拒否される並びはありません。プロキシクラスが持つメソッドは、シグネチャ一つに
つき一つです。そのメソッドは、API 仕様のとおり、並びの中でそのシグネチャのメソッドを持つ最初の
インタフェースの `Method` をハンドラーに渡し、宣言された戻り値の型のうち最も限定的な型を返します。
複数のインタフェースが同じシグネチャを異なる戻り値の型で宣言するとき（`P` の `Object v()` と、
`P` を継承する `Q` の `String v()`）、広い型を返すインタフェースを通した呼び出しにハンドラーが
広い型の値を返すと、JDK はその値を返し、このサブセットでは `ClassCastException` になります。
並び `P, Q` では、JDK は `P` を通した呼び出しに `P.v` を、`Q` を通した呼び出しに `Q.v` を渡し、
このサブセットはどちらにも `P.v` を渡します。インタフェースがジェネリックなインタフェースの
メソッドをオーバーライドするとき（`put(T)` に対する `put(String)`）、ジェネリックな
インタフェースを通した呼び出しに JDK はコンパイラーが作るブリッジメソッド（`put(Object)`）を渡し、
このサブセットはソースに書かれたメソッドを渡します。どのクラスも持てないシグネチャ（宣言された
戻り値の型の中に、ほかのすべての型に代入できる型がないもの）が複数あるとき、拒否のメッセージが
示すのは最初に見つかったシグネチャです。JDK がどれを示すかについて、API 仕様に定めはありません。
プロキシクラスは、名前（`jdk.proxy1.$Proxy<n>`。public でないインタフェースがあれば、その
パッケージの `$Proxy<n>`。番号はこのサブセット独自です）、インタフェース、スーパークラス、修飾子を
返します。自身のメンバー（ハンドラーを受け取るコンストラクターとメソッド）をリフレクションで
返すのは、その並びを宣言する項目がメンバーも宣言するとき（`native-image` と同じく
`"allPublicMethods": true` など）か、プログラムが `Proxy.getProxyClass` を呼ぶときです。それ以外では、
どの項目も宣言しないライブラリのクラスのメンバーと同じく拒否します。この場合 `native-image` が
返すのはコンストラクターだけです。メンバーを返すとき、`equals`、`hashCode`、`toString` は `Object`
のメソッドとして並びます（JDK のプロキシクラスはこれらを自身で宣言します）。プロキシクラスが宣言する
private なメンバーも JDK のものとは異なります。`Proxy.getProxyClass` は、`newProxyInstance` がその並び
から作るクラスを返します。受け付ける並びと拒否は `newProxyInstance` と同じです。
`InvocationHandler.invokeDefault` は、インタフェースのデフォルトメソッドをプロキシに対して実行し、
JDK が拒否する呼び出しを JDK と同じメッセージで拒否します。ただし、プリミティブ型の引数にボックスで
ない値を渡したときに JDK がメッセージの末尾に付けるモジュールの記述はなく、プリミティブ型の引数に
`null` を渡したときのメッセージもありません。プログラムが読む
アノテーションはそれ自身のクラスのオブジェクトであり、JDK のアノテーションはプロキシクラスの
インスタンスです。そのクラスに対する `Proxy.isProxyClass` は `false` を返し、アノテーションを渡した
`Proxy.getInvocationHandler` は `IllegalArgumentException` を投げます。そのクラスはリフレクションが
返すコンストラクタを宣言しません。JDK のプロキシクラスは `InvocationHandler` を受け取るコンストラクタを
宣言します。`getDeclaredConstructor()` は JDK と同じく `NoSuchMethodException` を投げます。そのクラスは
JDK のプロキシクラスと同じくどのクラスにも囲まれず、メンバークラスでもありません。`getEnclosingClass()` と
`getDeclaringClass()` は `null`、`isMemberClass()` は `false` で、修飾子に `static` はありません。アノテーション
インタフェースの並びのうち、どの呼び出しもクラスリテラルで書かず、どの項目も宣言しない並びの
プロキシクラスは、呼び出しのたびに `Method` を検索してハンドラーに渡します。渡す `Method` は前回のものと
`equals` で等しい別のオブジェクトで、JDK のプロキシクラスは毎回同じオブジェクトを渡します。このクラスの
メンバーは、プログラムが `Proxy.getProxyClass` を呼んでもリフレクションで返しません。`native-image` が
このクラスを持つのは、イメージに残る要素に付いたアノテーションと JDK 自身のアノテーションです。
このサブセットは、どこかのファイルが書いているアノテーションインタフェースすべてについてこのクラスを
持ち、JDK のアノテーションでもどのファイルも書いていないものについては持ちません。

**クラスファイルから読んだクラス**（[サードパーティのライブラリを使う](index.md#using-a-third-party-library)）
は、その命令が言うとおりのクラスをソースとして書いたもので、ソースで言えないことは別の形で言います。
静的初期化子の外で書き込む static フィールド（CGLIB のクラスがそうします）は `final` ではなく、JDK の
リフレクションは `final` と答えます。戻り値の型を狭めるブリッジメソッドはメンバーではなく、それが指す
メソッドが、そのパラメーターのただ一つのメソッドです。パラメーター名は `arg0`、`arg1` と続きます。名前を
残さないクラスファイルのパラメーターを、リフレクションがそう名付けるのと同じです。ジェネリックなシグネチャと
アノテーションは読まず、メンバーは消去された型です。上のどのクラスも宣言しないメソッドの呼び出しは、
JVM がその呼び出しを実行する場所で投げる `NoSuchMethodError` です。ループ、`invokedynamic`（ラムダや
javac の文字列連結）、モニター、サブルーチン、重なり合う例外ハンドラーの範囲をコードに持つクラスファイル、
synchronized か native のメソッドを持つクラスファイル、インタフェース、enum、レコード、入れ子のクラスを
宣言するクラスファイルは読みません。そのクラスはどのルートにもないクラスになり、
プログラム自身のコードが名前を挙げた場所で拒否され、ライブラリのコードが名前を挙げた場所では、そこを実行
したときに `NoClassDefFoundError` になります。警告が、クラスファイルが何を持つかを示します。

**メソッドハンドルはクラスオブジェクトが答えるメンバーであり、ハンドルの型のとおりに使います。**
ルックアップ（呼び出したクラスのアクセス権を持つ `MethodHandles.lookup()`、または
`publicLookup()`）は、メソッドを名前、引数の型、戻り値の型で、そのクラス、上位クラス、
インターフェースの順に探し、コンストラクタを引数の型で探します。探す対象はリフレクションが
答えるメンバー（上記）で、ルックアップのクラスが使えるかどうかもそこで決めます。`invokeExact` と
`invoke` の型は、コンパイラが呼び出しに与える型です。引数の静的な型（`null` は `Void`）と、
文なら `void`、キャストの被演算子ならキャストの型、それ以外は `Object` を返す型です。
`invokeExact` は型の異なるハンドルを拒否し、`invoke` は `asType` と同じく各引数と結果を変換
します。可変長引数のハンドルは、固定の引数より後ろの引数を配列にまとめます。拒否は JDK と同じ
例外と文言です。ただし JDK が自身のコードの内容で書く `NullPointerException` の文言は除きます。
JDK のクラスのメンバーは、リフレクションで実行できる場合に実行できます。定数で名指す
ルックアップ（クラスリテラル、名前、クラスリテラルの `MethodType.methodType`）は、その
メンバーをプログラムに含めます。同じ型を持つ 2 つのメソッド型は等しいものの、同一のオブジェクトでは
ありません。仕様はこれを許しています。

**リソースはコンパイル時に見つけます。** プログラムが読む内容はコンパイル時のファイルの内容です。
実行時に組み立てた名前は、ソースファイル（`.java`）、クラスファイル、名前がドットで始まる
ファイルとディレクトリを見つけません（ランチャーは見つけます）。ローダーが見つけうるファイルがプログラムに
含められる量を超えるときは、コンパイル時に拒否します（[リソース](index.md#resources)）。
プログラム自身の到達可能性メタデータがリソースを宣言しているときは、そうした名前は宣言したものだけを
見つけます。`native-image` と同じで、ランチャーはどのファイルでも見つけます。定数の名前は従来どおり
ファイルを見つけます。`native-image` はクラスリテラルの定数の名前のファイルだけを見つけ、それを組み立てた
名前でも見つけます。
ディレクトリのストリームが読む名前は文字の順に並びます（ランチャーはホストのデフォルトロケールの
照合順に並べます）。返すストリームは `ByteArrayInputStream` です。
JDK のクラスは、JDK 自身のものも含めてリソースを見つけません。プラットフォームローダーも
見つけません。リソースの URL はネイティブイメージと同じ `resource:/` とリソースのパス
（`resource:/app/data.txt`）です。ランチャーでは `file:` か `jar:file:` と、マシン上でファイルが
ある場所です。出力はコンパイルしたマシンのディレクトリを含みません。URL は出力に含めた内容を
読みます。それ以外の `URL` には読むものがなく、`openStream` は `FileNotFoundException` を投げます。
リソースの URL のテキストから作り直した URL も同じです（ネイティブイメージは読みます）。
メッセージの中のライブラリのファイルは、ソースパスのディレクトリからのパスか、jar のファイル名に
続くパス（`geo-sources.jar!/geo/Table.java`）で示し、マシン上の場所では示しません。`Class<?>` が示すサービスは、プログラムが持つクラスのものです。
`ResourceBundle.getBundle` が定数の基底名で見つけるバンドルクラスは、自身の名前のファイルにある
クラスか、そのメンバーです。`Control` の有効期間は、`TTL_DONT_CACHE` でなければバンドルを
保持し続けます。`needsReload` は呼びません。`Properties.loadFromXML` は JDK の
`InvalidPropertiesFormatException` と同じ文言で文書を拒否しますが、原因の例外を持ちません。
`Properties.store` が書く日付の行は `java.util.Date` のテキストです（前述）。

**どのクラスの保護ドメインも同じ 1 つで、コードソースを持ちません。**
`Class.getProtectionDomain()` は、どのクラスにも同じドメインを返します。このドメインには、
コードソースも、クラスローダーも、プリンシパルもありません。JDK は、JDK 自身のクラスには同じ
内容のドメインを返します。プログラムのクラスには、読み込み元のディレクトリまたはアーカイブを
コードソースとするドメインを返しますが、読み込み元にあたる場所はどのターゲットにもありません。
`native-image` は、そこに実行ファイルを返します。`CodeSource` は型だけで、その値はありません。
JDK にあるドメインのコンストラクタと、パーミッションはありません。

**ストリームは、結果を求めたスレッドで順に実行されます。** `parallel()` と
`parallelStream()` は記録されるだけです（`isParallel()` は `true` を返します）。要素は
ソースの順に 1 つずつ流れ、コレクターの `combiner` と、`collect`、`reduce` の第 3 引数は
呼ばれません。`flatMap` の中で作ったストリームは、最後の要素を取り出したとき、または
ストリームがそれ以上要素を求めなくなったとき（`findFirst`、`limit`、マッチ、`takeWhile`）に
閉じられます。ここまでは JDK と同じです。後の段が例外を投げた場合は閉じられません。JDK は
この場合も閉じます。`iterator()` と `Stream.concat` は、このストリームの要素を 1 つずつ
取り出します。JDK は全部を取り出してから最初の要素を渡します。
`Collectors.joining` は、区切り、接頭辞、接尾辞の `null` を、呼び出した時点で拒みます。JDK は
コレクターを使う時点で、メッセージを付けて拒みます。`toUnmodifiableMap` は関数の `null` を拒みますが、
JDK のメッセージにある引数名は付きません。`characteristics()` が `null` を返す、プログラム自身の
クラスのコレクターから `mapping`、`filtering`、`flatMapping` を作ると、その時点で拒みます。JDK は
`null` をそのまま引き継ぎます。このサブセットのクラスの
スプリッテレーターは分割しません。
`trySplit` は `null` を返します。スプリッテレーターで読んでいる途中にコレクションを変更すると、
次の要素を渡す前に `ConcurrentModificationException` が投げられます。JDK はその要素を
渡してから投げます。

**`mapMulti` とギャザラーは、1 つの要素に対して渡した要素を、後の段が求めるまで保持します。**
`mapMulti` の関数は、1 つの要素に対する処理を最後まで実行します。後の段が最初の要素を
受け取るのはその後です。JDK では、関数が要素を渡すたびに後の段が受け取り、`limit` を
超えた分も受け取ります。ギャザラーの `push` は、ストリームが要素を求めなくなるまで `true` を
返し、`isRejecting()` は `false` を返します。JDK では、後の段が必要な数を受け取った時点で、
1 つの要素を処理している途中でも値が変わります。そのため、`push` が `false` を返すまで
渡し続けるギャザラーは、ここでは終了しません。ストリームが渡す要素は JDK と同じです。
`Gatherers.mapConcurrent` が結果を渡すのは、実行中のマッピングが上限の数に達したときと、
ストリームが終わったときです。JDK は、終わった結果をそれより早く渡すことがあります。

**すでに整列しているストリームも、`sorted()` は並べ替えます。** 自然順に並んでいるストリーム
（`IntStream.range` や `TreeSet` のストリーム）の `sorted()` は、すべての要素を取り出してから
最初の要素を渡します。セットのストリームの `distinct()` は、各要素のハッシュコードを求めます。
JDK では、どちらも受け取った要素をそのまま渡します。ストリームに `spliterator()` を求める
プログラムでは、`sorted()` と `distinct()` は JDK と同じ動作になり、スプリッテレーターも JDK と
同じ内容を報告します。違いは 2 つです。`String.lines()` と `Files.lines` の見積もりは
`Long.MAX_VALUE` です。`chars()`、`codePoints()` と、要素が 2 つ未満のビルダーのストリームは、
`IMMUTABLE` を報告しません。独自の `spliterator()` を持つコレクションのうち、プログラム自身の
ソースにあるものは、JDK と同じくその `spliterator()` からストリームを作ります。ライブラリーの
ものは、イテレーターから作ります。

**ホストへの問い合わせには決まった値を返します。** `Runtime.availableProcessors()` は 1 です。
`.wasm` はオブジェクトが使うメモリの量を知ることができないため、`totalMemory()` と `freeMemory()` は
268435456、`maxMemory()` は `Long.MAX_VALUE` です。
`System.getProperty` は `line.separator`、`file.separator`、`path.separator` と、エンコーディング
（`file.encoding`、`native.encoding`、`stdin.encoding`、`stdout.encoding`、`stderr.encoding`。
どれも `UTF-8`）、`java.version` と `java.specification.version`（サブセットの API が従うリリースの
`25`）に答えます。定数で指定した `user.dir` は作業ディレクトリです（[ファイル](#files)）。
定数で指定した `org.graalvm.nativeimage.imagecode` は `runtime` です。GraalVM の `native-image`
が作ったイメージと同じ値で、JDK にはこのプロパティがありません。プログラムはそのイメージと同じく
事前にコンパイルされ、クラスファイルを読まないため、このプロパティを見るライブラリはイメージの中と
同じ道をたどります（Spring は AOT エンジンの出力から起動し、総称型をプロキシで包まず、実行時に
クラスを生成しません）。それ以外のキーは、`java.io.tmpdir` も含めて `null` です。
`System.setProperty` か `clearProperty` をそのキーに対して呼ぶプログラムは、イメージの中と同じく、
それ以降は与えた値を読みます（GraalVM の `native-image` は、`setProperty` に最初の値 `runtime`、
その後の取得に新しい値を返します）。定数、このキー、
ほかの同種のフィールド、それらだけから値を計算する static メソッドから値が決まる `static final` の
`boolean` または `String` のフィールド（Spring の `NativeDetector.inNativeImage`、`AotDetector` と
CGLIB のもの）は、
Spring のネイティブイメージ対応がイメージのビルド時に計算するのと同じく、コンパイル時に値が
決まります。そのフィールドを条件とする分岐のうち通らない側はコンパイルされません。また、クラスの
初期化が代入より前にそのフィールドを読んでも値を持っています（JDK では `false` か `null` です）。
プログラムがそのキーを設定または消去する場合（その名前か、プログラム自身のソースが計算する名前で）、
プロパティから決まるフィールドをコンパイル時に決めず、JDK と同じくクラスの初期化のときに代入します。
`System.gc()` は何もしません。
`System.getenv(name)` はホストの環境変数を返します。`.wasm` が読めるのは、ホストが渡した
変数です（`wasmtime run --env NAME=value`）。`getenv()` はすべての変数で、一度だけ読みます。
変更できない 1 つのマップで、JDK と同じく null とほかの型の名前を拒否します。クラスは
`Collections.unmodifiableMap` が返すものと同じで、JDK と同じく `java.util` のクラスですが、JDK の
`java.util.Collections$UnmodifiableMap` ではなく `java.util.ImmutableCollections$MapN` です。
例外のメッセージは独自です。

**アサーションは有効になりません。** `assert` 文はコンパイル時に検査しますが、どちらの式も
評価しません。`-ea` を付けずに起動した JDK と同じです。

## 任意の言語のロケール

**任意の言語のロケールを作れます。ロケールはルートか英語のロケールと同じように書くか、拒否します。**
`Locale.forLanguageTag`、`Locale.of`、コンストラクター、ビルダーは、JDK と同じく任意の言語、
文字体系、国、バリアント、拡張のロケールを作ります。ロケールが書くもの（`String.format`、`printf`、
`Formatter` の数値と語、`java.time` のフォーマッターの語とパターン、`DecimalStyle.of`、
フィールドや暦の名前、`Scanner` が読み `MessageFormat` が書く数値、`NumberFormat` と
`DateFormat` の記号とパターン）は、`ROOT` と、JDK がデータを
持たない言語（`xx`、`tlh`）ではルートのもの、`ENGLISH`、`US`、`UK`、`CANADA` では英語のものです。
それ以外のロケール（`fr`、`en-AU`、文字体系、バリアント、`-u-nu-arab` のような Unicode
キーワードを持つもの）は、プログラムがそのロケール自身のデータを必要とする位置で、名前を示す
`UnsupportedOperationException` で拒否します。`String.format(Locale.FRANCE, "%s", s)` と
`DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.FRANCE)` は書き、
`String.format(Locale.FRANCE, "%,d", n)` と `ofPattern("MMMM", Locale.FRANCE)` は拒否します。
書式のうちデータを必要とする変換は `%d`、`%e`、`%f`、`%g`、`%t` と、トルコ語、
アゼルバイジャン語、リトアニア語での大文字の変換です。`Locale.getAvailableLocales()` は、
ライブラリが文字列を書く 5 つ、`ROOT`、`ENGLISH`、`US`、`UK`、`CANADA` を返します。
デフォルトのロケールは、ホストの設定によらず `US` です。`Locale.setDefault` のあとは、ロケールを
取らないメンバーは、設定したロケールを取るメンバーと同じ動作になり、そのロケールを拒否する位置では
同じように拒否します。

**週はその地域のものです**（`WeekFields.of`、フォーマッターの週の文字）。国、または `-u-rg-`
キーワードが示す地域の週で、最初の曜日は `-u-fw-` キーワードが示すものです。国のないロケールは、
JDK と同じく日曜日に始まり 1 日を含みます。**ロケールを取る `toUpperCase` と `toLowerCase`** は
ルートと同じように文字を変えますが、トルコ語とアゼルバイジャン語（`I` と `ı`、`İ` と `i`）、
リトアニア語（アクセントの下でも `i` の点を残す）は別です。文字の結合クラスが必要な場合
（ほかの結合文字のあとの上の点）は拒否します。**`ResourceBundle`** は、デフォルトの `Control` が
挙げる任意のロケールの候補からバンドルを探します。`Chronology.ofLocale` と `localizedBy` は
ISO の暦を使います。`-u-ca-` キーワードが示す暦（`japanese`）、数字（`-u-nu-`）、地域
（`-u-rg-`）、ゾーン（`-u-tz-`）は拒否します。`DecimalStyle.getAvailableLocales()` は 5 つの
ロケールを返します。

## ファイル

**ファイルはホストのものです。`.wasm` では、ホストが事前に開いたディレクトリだけを使います。**
相対パスは作業ディレクトリを基準に解決します。`.wasm` は最初にプリオープンされたディレクトリを
作業ディレクトリとみなします。そのディレクトリが相対名で開かれている場合（`wasmtime run --dir .`）、
`getAbsolutePath`、`getCanonicalPath`、`toAbsolutePath`、`toRealPath` は相対パスを、`toURI` と
`toUri` は `file:` とそのパスからなる URI を返し、`System.getProperty("user.dir")` は null です。
ディレクトリを指定しない一時ファイルは `/tmp` に作ります。`.wasm` が `/tmp` に届くのは、ホストが
それをプリオープンした場合だけです。`.wasm` は、絶対パスを指すシンボリックリンクをたどらず、
読まず、作りません。そうしたリンクの先は存在しないものとして扱います（`exists` は false、属性は
`AccessDeniedException`）。そうしたリンクの `readSymbolicLink`、絶対パスを指す
`createSymbolicLink`、そうしたリンクを `NOFOLLOW_LINKS` 付きで `copy` することは
`AccessDeniedException` になります。`.wasm` はプリオープンの外のパスへのハードリンクも、そこでの
ハードリンクも作りません。`createLink` は `Operation not permitted` の `FileSystemException` になります。

**ファイルの種類、サイズ、時刻は、どのターゲットでもホストの `stat` が返すものです。`.wasm` では
その一部しか得られません。** WASI の `stat` にはファイルの作成時刻がないため、`.wasm` の
`creationTime` は最終更新時刻です。作成時刻を記録しないファイルシステムで JDK が返す値と同じです。
`.wasm` は 1970 年より前の時刻を書き込めません。そうした時刻は `1970-01-01T00:00:00Z` として書き込み、
Preview 1 では読み出しもその値になります。`fileKey()` はホストのデバイスと i ノードで、1 つのファイルの
2 つの名前では等しくなります。`isSameFile` が比べるのもこれです。`.wasm` では WASI ホストが返す数値で、
ファイルを区別できますが i ノードそのものではありません（wasmtime ではファイルの同一性から計算したハッシュ）。
テキストで名前を指定できる属性は、`basic` ビューと、インタープリターと JVM では `posix`、`unix`、
`owner` ビューのものです。Unix ホストの JDK には `dos` と `user` もあります。この 2 つはここでは
`UnsupportedOperationException`（`View 'dos' not available`）になり、
`supportedFileAttributeViews` にも含まれません。`getFileAttributeView` は `basic` ビューと、
ある場合は `posix` ビューと `owner` ビューを返し、ほかのビューには null を返します。

**パーミッションビット、所有者、ディスクの容量は、インタープリターと JVM ではホストのものです。
`.wasm` にはどれもありません。** インタープリターと JVM では、パスに対して何ができるかはホストの
`access(2)` が答えます。パーミッションビットの読み書きができ、作るファイルとコピーにも与えます
（JDK と同じく umask を除いた値）。一時ファイルは `rw-------`、一時ディレクトリは `rwx------` です。
所有者とグループの名前はホストのユーザーデータベースのものです。容量はパーティションのものです。
WASI にはパーミッションビットも所有者も `access` も `statvfs` もないため、`.wasm` は POSIX ビューの
ないファイルシステム、または判断できない場合の JDK と同じように答えます。`getOwner`、`setOwner`、
`PosixFileAttributes` を取る `readAttributes` は `UnsupportedOperationException` です。`posix`、
`unix`、`owner` ビューは名前で指定できず、`getFileAttributeView` はそれらに null を返し、
`supportedFileAttributeViews` は `basic` だけを返します。`getPosixFilePermissions` と `setPosixFilePermissions` は `UnsupportedOperationException` です。
ファイルを作るときの `posix:permissions` 属性は拒否します（`'posix:permissions' not supported as
initial attribute`）。ファイルとコピーのビットはホストの既定値です。`canExecute` と `isExecutable`
は false、ディレクトリの `canWrite` と `isWritable` は false、ファイルの `canRead` と `canWrite`
は開けるかどうか、設定するメソッド（`setReadable` など）は false です。`getTotalSpace`、
`getFreeSpace`、`getUsableSpace` は 0 です。

**動作の異なるメンバーと、ないメンバーがあります。** `RandomAccessFile.setLength` でファイルを短くすると、
残すバイトを書き直します。
`StandardOpenOption.SYNC`、`DSYNC`、`SPARSE` は何も変えません。
`Path` はすべて、このサブセット独自の 1 つのクラスです（`getClass()` が返すもの）。ただ 1 つの
`FileSystem` も同様です。角かっこの中が空のグロブ（`[]`、`[!]`）は、このサブセット独自の文言で
拒否します。次のメンバーはなく、名前を示して拒否します。`Path.register`。
`FileSystem.getUserPrincipalLookupService`、`dos` ビューと `user` ビュー
（`DosFileAttributes`、`UserDefinedFileAttributeView` など）。
`FileDescriptor` とチャネル。
ファイルに対する `FileSystems.newFileSystem` はプロバイダーを見つけられません
（`ProviderNotFoundException`）。アーカイブをファイルシステムとして読むことはできません。

**ブラウザーでは、ファイルに触れるプログラムと `user.dir` を尋ねるプログラムを実行前に拒否します。**
ページにはファイルシステムがないためです。パスを計算するだけのプログラムは実行します。

## バッファー

**バッファーのクラスはサブセットのものです。** バッファーの `getClass().getName()` は、それを作った
クラス（`java.nio.ByteBuffer`、`java.nio.IntBuffer`）です。バイトバッファーのビューでは
サブセット独自のクラス（`java.nio.ByteBufferAsIntBuffer`）です。JDK は種類ごとの名前
（`java.nio.HeapByteBuffer`、`java.nio.DirectByteBuffer`、`java.nio.ByteBufferAsIntBufferB`）を
返します。`toString()` は JDK と同じく種類の名前を示します。ダイレクトバッファーも配列ですが、
その配列は渡しません。文字セットのコーダーのクラスもサブセット独自のもの
（`java.nio.charset.StandardCharsetEncoder`）です。

**ネイティブのバイト順はどのターゲットでもリトルエンディアンです。** `ByteOrder.nativeOrder()` と、
バイトバッファーのビューではないバッファーの `order()` は、wasm モジュールのメモリと同じく
`LITTLE_ENDIAN` です。ビッグエンディアンの機械の JDK は `BIG_ENDIAN` を返します。

**`CharBuffer` はテキストをそのままラップします。** `String` ではない `CharSequence` は `charAt`
で読むので、基本多言語面の外の文字は 1 要素です。JDK では 2 要素です。

**`Charset.encode` は `getBytes` と同じバイトを書きます。** `getBytes` が相手のないサロゲートを
3 バイトにする場合は（[動作が異なる点](#what-differs)）、`encode` も 3 バイトにします。
`CharsetEncoder` は JDK と同じく、これを不正な入力とみなして置換値の `?` を書きます。

**ダイレクトバッファーは、どの単位サイズでも割り切れるアドレスから始まります。**
ダイレクトバッファーの `alignmentOffset` と `alignedSlice` はそのように答えるので、16 バイト
までの単位では JDK と同じ値になります。それより大きい単位では、JDK の値はバッファーを
確保した位置によって変わります。ヒープバッファーは JDK と同じく 1 バイトの単位にだけ答え、
それより大きい単位は拒否します。

**次のものはありません。** 名前を示して拒否します。チャネルです。

## スレッド

**インタープリターでは、仮想スレッドはホストのスタックのままです。** プログラムが開始した
スレッド（`new Thread`、プールや `CompletableFuture` のスレッド）は、プログラムのスタック
サイズ（`--stack`、既定 16 MiB）を持つプラットフォームスレッドであり、JDK のスレッドが
保持できる深さの再帰が JDK と同じように動きます。仮想スレッド（`Thread.ofVirtual`、
`startVirtualThread`）にはスタックサイズを指定できないため、通常の再帰メソッドの呼び出しを
1,266 回までしか保持できませんでした（JDK の仮想スレッドは 18,047 回、2027-01-01 実測）。
スレッドが捕捉しなかったスタックオーバーフローは、標準エラーに
`Exception in thread "<name>" java.lang.StackOverflowError`（フレームなし）を書き出し、その
スレッドだけを終了します。future の `get` は原因が `StackOverflowError` の
`ExecutionException` を投げ、`exceptionally` や uncaught ハンドラーもその例外を受け取ります。

**`.wasm` のスレッドは、交代しながら 1 つずつ実行されます。** `.wasm` にはスタックが 1 本しか
ないため、スレッドは待機するまで実行を続け、待機したときに、実行できる別のスレッドへ交代
します。待機するのは、`wait`、`join`、`sleep`、`yield` を呼んだときと、別のスレッドが保持
しているモニターに入ろうとしたときです。開始されたスレッドは、開始した側のスレッドが
待機したときに初めて動きます。言語仕様はスレッドに実行の順番を保証していないため、この
実行順序はどれも仕様の範囲内です。違いが現れるのは次の 4 種類のプログラムです。

- 待機しないループは、別のスレッドへ交代しません。ただし、別のスレッドが書き込む値を言語
  仕様の定める方法で読むループは、およそ 1000 回に 1 回交代します。該当するのは、`volatile`
  フィールド、アトミッククラス、`synchronized` のメソッドまたはブロック、割り込みの状態を
  読むループです。一方、自身の進み方で終わるループ（要素を取り出しながらイテレーターを
  たどるループ、上限まで添字を増やすループ）と、条件と脱出がループ内で計算するローカル変数
  だけで決まるループは、本体で何を呼んでも交代しません。通常のフィールドだけを読むループ、
  本体の中でインターフェース型の変数を通じて問い合わせるループ
  （`while (true) { if (future.isDone()) break; }`）、そうした読み出しが `throw` で投げる
  例外を作る処理の中にしかないループ（`SQLException` のコンストラクターは `DriverManager` の
  ログライターを読みます）、スレッドがモニターを保持したまま回るループも同じく交代しません。これらのループは、終了するまでほかのスレッドを動かしません。
  ループの中で `Thread.yield()` または `sleep` を呼べば交代します。
- すべてのスレッドが互いを待って進めなくなったプログラムは、標準エラーにその旨のメッセージを
  書き出し、ステータス 1 で終了します。JDK では待ち続けます。該当するのは、2 つのスレッドが
  相手の入ろうとするモニターをそれぞれ保持している場合、シャットダウンしないプールがある
  場合、キャンセルしない `Timer` がある場合です。`wasmtime serve` の下でリクエストを受ける
  プログラムは、この形では終了しません。待機中のリクエストが、次のリクエストの処理を
  待っている場合があるからです（[HTTP サーバー](#the-http-server)）。
- `String.format` または `printf` が呼び出す `toString()` と `hashCode()`、および報告される
  例外の `toString()` は、待機できません。たとえば `synchronized` な `toString()` のモニターを
  スリープ中のスレッドが保持していると、待機が必要になります。このときプログラムは、上と
  同じくメッセージを書き出してステータス 1 で終了します。
- Common Lisp のプログラムが読み込む `main` のない Java ファイルは、スレッドまたはサーバーを
  開始するとコンパイル時に拒否されます。

**`--optimize=closed` では、スレッドが関数をその途中で離れることはありません。** プログラムが
開始したスレッドは、実行中のスレッドが待機するところ（`join`、`wait`、`sleep`、ロック、
`yield`）か、そのスレッドが終わるところで、開始された順に最後まで動きます。リクエストは、
ホストの呼び出しの上で、そのリクエストが開始したスレッドとともに、レスポンスが終わるまで動きます
（[関数の途中でスレッドを切り替えない](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)）。
この実行順序はどれも言語仕様の範囲内です。することのないプールのスレッド（タスクのない
ワーカー、実行時刻の来たタスクのないスケジュール付きプールや `Timer` のスレッド）は、その場で
待ち続けません。同じスレッドのまま、ローカル変数と状態も保ったまま、タスク、シャットダウン、
割り込み、または時刻に起こされたところで先に進みます。そのためプールは JDK のプールと同じように
動きます。`CompletableFuture` の `...Async` メソッドと `HttpClient.sendAsync` が使うプールも
同じです。自分の下にいるスレッド（自分が終わるまで先に進めない）を待つことになるスレッドは、
標準エラーにメッセージを書き出し、ステータス 1 でプログラムを終了します。JDK では先に進みます。
該当するのは、仕事を互いに受け渡す 2 本のスレッドや、自分を渡したスレッドが次にすることを
待つタスクです。`main` の終わりに、デーモンでないプールのスレッドは、キープアライブの時間が
切れるまでプログラムを終わらせません。時間のないもの（シャットダウンしないプールのもの）が
残ると、同じくメッセージを書き出して終了します。JDK では待ち続けます。別のスレッドだけが
終わらせるループで、待機も `yield` もしないものは終わりません。サーバーのコンポーネントの
`main` が、`start()` のあとで、リクエストがもたらすものを待つと、インスタンスは開始時に
同じように終わります。`main` は待たずに終わらせます。

**`--optimize=closed` では、`--no-wasi` モジュールの起動処理はコンパイル時に実行済みです。**
static 初期化子と `main` はコンパイル時に実行され、モジュールはそれらが残したオブジェクトから
始まります
（[起動処理をコンパイル時に実行する](../compiling/wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)）。
起動処理が読んだ時刻はコンパイルの時刻です。JDK はプロセスの起動ごとに時刻を読みます。
それ以外のもの（エントロピー、ファイル、ソケット）をホストに求める起動処理は、ほかのレベルと
同じくモジュールの開始時に実行されます。コンポーネントの起動処理がコンパイル時に実行済みに
なるのは、ホストに時刻も含めて何も尋ねない場合と、ビルドがそれを明示的に求めた場合です。
後者では、起動処理が尋ねた環境変数、引数、ファイルは、ホストに何があっても「ない」ものに
なります。`String.intern()` が文字列定数を返すのは、モジュールが
まだ実行しうるコードがその定数を使うか、起動処理が残したオブジェクトがその定数を保持する場合
だけです。それ以外の定数と同じ内容の文字列を作って intern すると、ネイティブイメージと同じく
その文字列自身が返ります。JDK はその定数を返します。

**ブラウザでは、スレッドを開始するプログラムを `.wasm` として実行します。** このサイトの
**Run** とプレイグラウンドは、プログラムをブラウザの中のインタープリターで実行します。
ブラウザの中のインタープリターにはスタックが 1 本しかなく、待機中のスレッドを残して別の
スレッドへ交代することができません。そのため、スレッドを開始しうるプログラム全体は、ページの
中で Preview 1 の `.wasm` にコンパイルし、ブラウザがそれを実行します。スレッドは上記のとおり
交代しながら動き、使える機能は Preview 1 のモジュールと同じです。ただし、HTTP リクエストは
ブラウザが送り（[HTTP クライアント](#the-http-client)）、ローカルのタイムゾーンはブラウザの
ものです。プレイグラウンドの REPL に入力したコードはインタープリターで実行するため、REPL では
スレッドを開始できません。`start()` はメッセージを出して拒否されます。スレッドを開始する
コードは、プログラム全体をプレイグラウンドの **Run source** で実行します。

**モニターも `volatile` も使わずに共有したデータの見え方は、ホストに従います。**
インタープリターと JVM では、2 つのスレッドがどちらも使わずに読み書きするフィールドから、
古い値が読まれることがあります。これは言語仕様が許す動作です。`volatile`、`synchronized`、
`Thread.start`、`join` による順序付けは言語仕様のとおりです。

**プールには JDK と異なる点があります。** プログラムが `getQueue()` に直接入れたタスクは、次の
`execute` まで実行されません。スケジュール実行のプールはタスクを独自の表に保持するため、
`getQueue()` は空です。`CompletableFuture.defaultExecutor()` はステージを実行するプールを
返しますが、これは `ForkJoinPool.commonPool()` が返すオブジェクトとは別のものです。
`LongAccumulator` と `DoubleAccumulator` は値を 1 つだけ保持します。JDK はスレッドごとに
値を畳み込んでから合わせるため、渡した値が関数の単位元であることを前提にします。
`ForkJoinPool` は、タスクを実行できるスレッドが空いていなければ
スレッドを開始します。そのため並列度は問い合わせに答えるだけの数値で、`new ForkJoinPool()`
では 2、共通プールでは 1 です。タスクが投げた例外は、そのまま再スローされます。JDK は、
別のスレッドがタスクを実行した場合、元の例外を原因に持つ同じクラスの例外を投げます。

**`ConcurrentHashMap` の走査順は JDK 25 と同じです。** ただし、チェーンが 64 本以上ある
テーブルで、1 本のチェーンに 9 個のキーが入った場合の順序は一致しません。

**`ConcurrentSkipListMap` のイテレータは、最後に返したキーの次のキーを読みます。** 先に読んだ
エントリは、その後に削除されていても返し、変更を拒否しません。そうした削除の後に 2 つのキーの間へ
置かれたキーもここでは返しますが、JDK のイテレータは飛ばすことがあります。`compute`、`merge` などに
渡した関数は、マップのモニターの中で 1 回だけ実行されます。

**`ConcurrentLinkedQueue`、`ConcurrentLinkedDeque`、ブロッキングキューのイテレータは、作られた時点の
要素をたどります。** その `remove` は、返した要素をキューから取り除きます。その間にキューが変わり、
その要素が複数あるときは、等しい最初の要素（逆向きにたどるときは最後の要素）を取り除きます。
JDK のイテレータは返した要素そのものを取り除きます。

**`wait` で通知を受けたスレッドの状態は、`WAITING` のままの場合があります。** ほかのスレッドが
保持しているモニターに入るのを待っているスレッドに対して、`getState` は `BLOCKED` を返します。
一方、`wait` で通知を受けてモニターを取り直そうとしているスレッドに対しては、モニターを
取り直すまで `WAITING` または `TIMED_WAITING` を返すことがあります。

**フィールドアップデーターは、クラスリテラルと定数の名前から作ります。**
`AtomicIntegerFieldUpdater.newUpdater(Node.class, "next")` は書かれた場所で読まれるので、
クラスはクラスリテラル（キャストで囲んだもの、`(Class<Node>) Node.class` も含みます）、名前は
定数でなければなりません。それ以外の呼び出しは、コンパイル時に名前を挙げて拒否されます。
フィールドの問題（その名前のフィールドがない、呼び出すクラスから届かない、型が違う、`volatile`
でない、`static` である）は、JDK と同じ例外が呼び出しの実行時に投げられます。同じ値の 2 つの
ボックスは、`==` と同じく（[動作が異なる点](#what-differs)）、ボックスのフィールドを入れ替える
操作でも同じオブジェクトです。

**スレッドの番号は rontolisp 独自のものです。** `threadId()` と `toString()` に含まれる番号は、
プログラムのスレッドを 1 から数えた値です。

**`System.exit` を呼ぶシャットダウンフックはプログラムを終了します。** 標準エラーに 1 行を書き、
ステータス 1 で終了します。JDK ではフックがそこで永久に待ち、プログラムも終了しません。フックは
追加した順に開始します。JDK はこの順序を保証しません。

## HTTP クライアント

**リクエストは、ターゲットのトランスポートが送ります**
（[`rontolisp:fetch`](../guides/http-fetch.md)）。接続に関する設定はトランスポートが決める
ため、対応するメンバーはありません。プロキシ、認証、`SSLContext`、WebSocket です。`version(..)` で指定した値は保持され、問い合わせには答えますが、どの
トランスポートもこの値を読みません。応答の `version()` は、実際に使われたバージョンに
かかわらず `HTTP_1_1` です。`User-Agent` を指定していないリクエストには、rontolisp の
`User-Agent` が付きます。

**時間制限はトランスポートがミリ秒単位で数えます。** `timeout` と `connectTimeout` は、
[`rontolisp:fetch`](../reference/functions/rontolisp-fetch.md) の `:first-byte-timeout` と
`:connect-timeout` です。1 ミリ秒に満たない時間は 1 ミリ秒として扱い、応答のボディの受信に
時間制限はありません。コンポーネントでは、`timeout` の時間を接続に対して一度、応答の開始に
対してもう一度数えます。ホストが取得する (`--host-fetch`) `--no-wasi` のリアクターでは、
クライアントの `connectTimeout` は保持され問い合わせにも答えますが、効きません。接続は
ホストが自身の制限の下で行います。
どのビルダーにも時間制限を渡していないプログラムでは、プログラム自身のクラスの
`HttpRequest` が `timeout()` で時間を返すと、リクエストを送る時点で
`UnsupportedOperationException` になります。

**送れるメソッドは `GET`、`HEAD`、`POST`、`PUT`、`DELETE`、`OPTIONS`、`PATCH` です。** ビルダーが
受け付けたそれ以外のメソッド（`TRACE`、`get`）と `expectContinue(true)` は、リクエストを送る
時点で `UnsupportedOperationException` になります。

**ボディは全体をまとめて読みます。** `send` が戻るのも、`sendAsync` のフューチャーが完了する
のも、応答をすべて受け取ったあとです。そのため、`BodyHandlers.ofInputStream()` が返す
ストリームは、受信済みのボディを読みます。`BodyPublishers.ofInputStream` のストリームは、
リクエストを送る前に終わりまで読まれます。`BodyPublishers.fromPublisher` のパブリッシャーも同じで、
リクエストを送る前にすべての要素を受け取ります。JDK は要素を 1 つずつ要求しますが、ここでは
すべてを一度に要求します（`request(Long.MAX_VALUE)`）。ボディをどう区切って送るかは、作り方では
なくトランスポートで決まります。インタプリタ、JVM バックエンド、`--native` の実行ファイル、
`wasmtime` 上のコンポーネントは、どのボディにも長さを付けて送ります。`--host-fetch` でコンパイル
したモジュールでは、node や Worker の `fetch` が同じように長さを付けて送ります。コンポーネントは、
ボディのない `DELETE` を中身が空のチャンクで送ります。JDK は、文字列、配列、長さを指定した
パブリッシャーには長さを付け、ストリームと長さを指定しないパブリッシャーはチャンクで送ります。
`BodyHandler` は `BodySubscribers` の
サブスクライバーから 1 つを選ぶ関数として書き、リクエストのボディは `BodyPublishers` で作ります。
プログラムが独自に実装した `BodySubscriber` と `BodyPublisher` は、使われた時点で
`UnsupportedOperationException` になります。`BodyHandlers.ofString()` は、応答の `Content-Type`
が示す文字セットが UTF-8、ISO-8859-1、US-ASCII のいずれかであればその文字セットで読み、
それ以外は UTF-8 として読みます。`ofString(charset)` には、どの文字セットも指定できます。

**失敗は、トランスポートのメッセージを持つ `IOException` です。** 接続を拒否された場合は、
どのバックエンドでも `ConnectException` になります。JDK にはこのほかにも例外クラスがあります
（`UnknownHostException`、`SSLHandshakeException`）。

**`sendAsync` のフューチャーは、共通プールのスレッドで完了します。** クライアントに
`executor` を指定した場合は、そのエグゼキューターのスレッドで完了します。`.wasm` では
[スレッドが交代しながら実行されます](#threads)。コンポーネントと `--native` の実行ファイル
では、応答を待つスレッドは `sleep` で待つスレッドと同じように扱われ、そのあいだもほかの
スレッドは実行されます。そのため、`main` からプログラム自身のサーバーにリクエストを送る
こともできます。

**ブラウザでは、リクエストをブラウザが送ります。** このサイトの **Run** とプレイグラウンドは、
ページが送るのと同じ方法でリクエストを送ります。そのため、ほかのサイトが応答するのは、
そのサイトがページに許可したリクエスト（CORS）だけです。リダイレクトは `followRedirects` の
指定にかかわらずブラウザがたどり、ブラウザが展開できる `Content-Encoding`（gzip など）の応答は
展開したものを読み、`User-Agent` はブラウザのものになります。接続の拒否を含め、失敗は
ブラウザのメッセージを持つ `IOException` になります。クライアントの `connectTimeout` は
効きません。リクエストの `timeout` が効くのは、クロスオリジン分離されたページで
プレイグラウンドがプログラムをインタプリタで実行する場合です。それ以外では、`timeout` を
指定したリクエストは `IOException` になります。スレッドを開始するプログラムは、リクエストを作った時点で送り、応答を
すべて受け取るまでその場で待ちます。そのあいだ、ほかのスレッドは動きません。

**クッキーはクライアント自身が扱います。** クッキーハンドラーを渡したクライアントは、
リダイレクト先へのものも含めて、リクエストを送る前にハンドラーに問い合わせ、受け取った応答を
ハンドラーに渡します。これは JDK のクライアントと同じです。ストアを指定せずに作った
`CookieManager` のストアは、パスの長さが同じクッキーを、保持した順に送ります。ドメインが
ホストに一致するクッキーが先です。JDK は別の順に送ることがあり、`getURIs` も JDK 独自の順で
返します。`put` が読めない `Set-Cookie` フィールドは、何も記録せずに読み飛ばします（JDK は
ログに記録します）。`CookieHandler.setDefault` で指定したハンドラーは保持され、問い合わせには
答えますが、JDK の `HttpClient` と同じく、どこからも使われません。ハンドラーの `get` が `null` を
返したときの `IOException` のメッセージは、JDK と一致しません。

**`URI`** は、JDK と同じ検査を同じメッセージで行います。ただし、角括弧で囲んだアドレスに
ついては、使われている文字だけを検査します。`hashCode` の値は JDK と一致せず、`compareTo` は
文字列としての順序で比較します。複数の部分を取るコンストラクタ、`normalize`、`relativize`、
`toASCIIString` はありません。

**`URL`** は、JDK がハンドラーを持つプロトコルと、ネイティブイメージの `resource` について、
JDK と同じ分け方と拒否を同じメッセージで行います。`equals` はホストを文字列で比較します（JDK は
まずアドレスを問い合わせます）。`hashCode` の値は JDK と一致しません。`URL.of`、コンテキストと
文字列を取るコンストラクタ、`getContent` はありません。`openConnection` は `openStream` と同じものを
読み、長さはネイティブイメージと同じです（ディレクトリは -1）。

## HTTP サーバー

**サーバーは、ターゲットのトランスポートを通してリクエストを受けます。** これは Clack
アプリケーションが使うものと同じトランスポートです。接続に関する設定はトランスポートが
決めるため、`HttpsServer` とその設定のクラスはありません。バックログの値は読まれません。
1 つのプログラムが使えるサーバーは 1 つです。サーバーをバインドしているあいだに別のサーバーを
バインドすると、`UnsupportedOperationException` になります。

**`SimpleFileServer` は、ファイルのあるターゲットで動きます。** インタープリター、JVM、
`--native` の実行ファイルです。`wasmtime serve` と `--no-wasi` のリアクターにはディレクトリが
ないため、`createFileHandler` と `createFileServer` は `IllegalArgumentException: Path does
not exist` を投げます。ファイルのタイプは、JDK 25 がその拡張子に返すものです。調べたのは、
英小文字と数字で 3 文字までのすべての拡張子と、一般的なレジストリにある拡張子です。それ以外の
拡張子は `application/octet-stream` になります。ファイルは全体を読み込んでから送られます。
`getResponseHeaders()` が持つのはハンドラーが設定したフィールドだけで、JDK の exchange が
ヘッダーの送信時に加える `Date` と長さのフィールドは含みません。`createOutputFilter` の
`VERBOSE` の行は、JDK と同じくそれらを含めて書きます。ただし、HTTP/1.0 のリクエストの
`Connection` フィールドは書きません。

**`wasmtime serve` では、ポートとプログラムの寿命をホストが管理します。** `create` に渡した
アドレスはバインドされず（使われるのは `--addr` です）、`getAddress()` は渡されたアドレスを
そのまま返します。ホストは、必要に応じてプログラムのインスタンスを起動します。wasmtime 51
は、1 つのインスタンスに最大 128 個のリクエストを渡します。同時に渡すのは 16 個までです。
処理中のリクエストがない状態が 1 秒間続くと、そのインスタンスを破棄します。そのため、static
フィールドの値が保たれるのは、そのインスタンスが破棄されるまでです。インスタンスの起動は、
`main` が終わるか、実行できるスレッドがなくなった時点で終わります。それ以降、プログラムが
動くのは、ホストがそのインスタンスのリクエストを処理中として扱っているあいだです。応答を
返したあとのリクエストも、プログラムのスレッドが時刻を待っているあいだ、またはその
リクエストの処理中にホストへ送ったリクエストの応答を待っているあいだは、処理中として
扱われます。したがって、ハンドラーがスケジュールしたタスクは、ハンドラーが応答したあとに
実行されます。インスタンスはリクエストのために起動され、リクエストより前には起動されません。
`main` はインスタンスの最初のリクエストが届いたときに実行され、`main` がスリープさせた
スレッドは指定の時刻に再開します。それまでそのリクエストは処理中として扱われます。`stop` を
呼んだインスタンスは、ホストに破棄されるまで 503 を返します。`wasi:http` は、接続元の
アドレスも、リクエストを受けたポートもハンドラーに伝えません。`getRemoteAddress()` は
`0.0.0.0:0` を返し、`getLocalAddress()` のポートは 80 です。

**スタックが 1 本のターゲットでは、リクエストはプログラムのスレッドの 1 つとして、ほかの
スレッドと交代しながら実行されます**（[スレッド](#threads)）。そのため、`--native` の
実行ファイルとコンポーネントでも、ハンドラーはほかのスレッドを待つことができ、`main` は
`start()` のあとで待ち続けることができます。他のスレッドにターンを譲らずに動き続ける
スレッドがあるあいだは、どのリクエストにも応答できません。

- `--native` の実行ファイルが次のリクエストを受け取るのは、スレッドのターンのときと、
  実行できるスレッドがなくなったときです。ハンドラーが待機すれば（スリープ、ほかの
  スレッド、送ったリクエストの応答）、そのあいだに次のリクエストを受け取ります。交代
  しながら回るループも、ターンのときに次のリクエストを受け取ります。実行できるスレッドが
  なくなれば、実行ファイルは次のリクエストを待ちます。
- `wasmtime serve` では、ハンドラーが待機しているあいだ、ホストは同じインスタンスに別の
  リクエストを渡します。スリープ、ほかのスレッドの終了、自分が送ったリクエストの応答、
  別のリクエストの処理のどれを待っていても同じです。

  ```console
  server.createContext("/held", exchange -> {
      RELEASED.await();                     // /release が届くと応答する
      exchange.sendResponseHeaders(204, -1);
  });
  server.createContext("/release", exchange -> {
      RELEASED.countDown();
      exchange.sendResponseHeaders(204, -1);
  });
  ```

  ただし、待機を終わらせるリクエストは、待機しているリクエストと同じインスタンスに届く
  必要があります。どのインスタンスに渡すかはホストが決めます。wasmtime 51 は、すべての
  リクエストが待機中のインスタンスには次のリクエストを渡しますが、複数のリクエストが同時に
  届くと別のインスタンスを起動することがあります。待っているものが届かないリクエストは、
  ホストが打ち切るまで待ち続けます。

**`--optimize=closed` では、コンポーネントのインスタンスはリクエストを 1 つずつ処理します。**
待っているハンドラーは、そのインスタンスをふさぎます。そのあいだにホストが渡したリクエストは、
その後で応答されます。上の `/held` には応答がありません。待ちを終わらせるスレッドが残って
いないので、インスタンスは標準エラーにメッセージを書き出して終わり、そのリクエストにはホストの
`500` が返るか、接続が切れます。ホストは次のインスタンスを起動します。ほかのスレッドを待つ
待ちの期限が、リクエストの実行が始まってから 30 秒より先にある場合と、30 秒を過ぎてから待ちを
始めた場合も同じです。ハンドラーが戻ったあとで応答されるエクスチェンジ（プールのタスク、時刻の
来たタスク、別のリクエストが応答するもの）は、そのあいだ何もふさぎません。
`java.net.http.HttpClient` の応答と、ソケットの接続・`accept`・読み込みも、インスタンスを
ふさいだまま待ちます。同じインスタンスへのリクエストが返すはずのものを待つと、30 秒後に
インスタンスが終わります
（[関数の途中でスレッドを切り替えない](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)）。

**`--no-wasi` のリアクターは、リクエスト 1 つずつ呼び出され、1 回の呼び出しの中では時間が
進みません（ビルドが `--host-timer` を指定した場合を除きます）。** リアクターの時計は、ホストが呼び出しの前に設定した時刻です。呼び出しは、
リクエストのエクスチェンジに応答した時点で戻り、ハンドラーはそれまでプログラムのスレッドを
待つことができます。一方、エクスチェンジに応答する前に、その呼び出しの中で終わらせられない
待機（スリープ、時間制限付きの待機、別のリクエストの処理を待つ待機）があると、インスタンスを
終了させます。`System.exit` と、`main` が捕捉しなかった例外も同じです。このときホストの
呼び出しは失敗し、生成された Worker は `500` を返して、次のリクエストでプログラムを最初から
開始します。呼び出しの中のどのスレッドも応答せず、応答するために時間を待つスレッドもない
エクスチェンジには、呼び出しの終わりに `500` を返します。`--host-timer` を指定すると、ホストが
JSPI を通じてプログラムを待ちます。時刻を待つ待機はホストのタイマーで待ち、どのスレッドも進めない
リクエストはホストで待機し、その間ホストは別のリクエストでプログラムを呼べます。そのため、
あるリクエストは別のリクエストの処理を待てますし、何も応答しないエクスチェンジは JDK と同じく
開いたまま残ります。スレッドは JDK と同じく最後の応答のあとも動きます。ホストはスレッドに
残った仕事のためにプログラムをもう一度呼び、生成された Worker はその呼び出しを `ctx.waitUntil`
に渡すので、プラットフォームが Worker を生かしている間は続きます。プログラムの出力は、ビルドが `--host-output` を
指定しない限り捨てられます。指定すれば出力は Worker のログになり、インスタンスを終わらせたものの
報告もそこに出ます。ホストの
`Request` は、`wasi:http` と同じく接続元のアドレスもポートもハンドラーに伝えず、`TRACE`
リクエストを受け付けません。ホストの `Headers` は、フィールドの値を `, ` でつなぎます。
複数回設定されたレスポンスフィールドは 1 行で送られ（`Set-Cookie` を除きます）、複数回送られた
リクエストフィールドは、ハンドラーには 1 つの値として届きます。ほかのターゲットでは、JDK と同じく
値は別々のままです。

**ハンドラーはエグゼキューターのスレッドで実行され、エクスチェンジは JDK と同じくハンドラーが
戻ったあとも残ります。** エグゼキューターのないサーバーでは、リクエストを受け取るスレッドが
ハンドラーを 1 つずつ実行します。このスレッドの名前は、JDK と同じ `HTTP-Dispatcher` です。
エグゼキューターを設定したサーバーでは、このスレッドがリクエストをエグゼキューターに渡し、
次のリクエストへ進みます。ハンドラーが応答しないまま戻ったエクスチェンジには、あとから
応答したスレッド（別のリクエストのハンドラーや、プログラムのスレッド）がそのまま応答し、
それまでどのスレッドも占有しません。誰も応答しないエクスチェンジは、サーバーが止まるまで
開いたままです。

**チャンクで送るボディは、インタプリタ、JVM、`wasmtime serve` では書き込みのたびに
送られます。** `sendResponseHeaders(status, 0)` のあとの書き込みは、これらのターゲットでは、
書き込みが戻った時点でそのチャンクが送信されています。`--native` の実行ファイルと
`--no-wasi` のリアクターは、ボディが終わってから、長さを付けてボディ全体を送ります。
長さを事前に知らせたボディは、その長さをすべて書き込んだ時点で送られます。レスポンスの
区切り方はトランスポートが決めるため、ハンドラーが設定した `Content-Length` と
`Transfer-Encoding` は捨てられます。

**失敗したリクエストにも応答があります。** ハンドラー、フィルター、オーセンティケーターが
例外を投げた場合、ヘッダーを送らずにエクスチェンジを閉じた場合、ボディが知らせた長さに
満たないまま閉じた場合は、ボディのない 500 を返します。JDK は、これらの場合に接続を閉じます。
エグゼキューターがリクエストを受け付けなかった場合も 500 です。`start()` のあとで `main` が
例外を捕捉しなかった場合、プログラムは終了します。

**`sendResponseHeaders(status, 0)` のあとでハンドラーが例外を投げると、ボディが途中で
切れます。** JDK と同じく、最後のチャンクを送らずに接続を閉じます。`wasmtime serve` では、
ヘッダーがまだ送り出されていなければ何も送りません。`--native` の実行ファイルと Worker は
その時点でまだ何も送っておらず、アプリケーションが失敗したときの 500 を返します。ボディは
`Internal Server Error` です。この 2 つと `wasmtime serve` は、例外を標準エラー出力
（Worker ではそのログ）に書きます。JDK は何も書きません。

**`stop` は、JDK と同じように遅延時間を待ちます。** 待つのは、処理中のリクエストすべてに
応答するか、遅延時間が過ぎるまでです。自分のリクエストに応答する前のハンドラーが呼んだ
`stop` は、遅延時間いっぱいまで待ちます。そのあと、まだ処理中のエクスチェンジの接続を切ります。
JDK の `stop` は、ハンドラーが例外を投げたあとやクライアントが接続を閉じたあと、またはリクエストが
途中までしか届いていないときにも、遅延時間いっぱいまで待つことがあります。rontolisp の `stop` は、
どの場合も待ちません。

**リクエストは、ハンドラーが動く前にすべて読み込まれています。** ボディは読み込み済みです。
チャンクで送るボディを閉じたあとに書き込むと、`stream closed` というメッセージの
`IOException` になります。JDK は、この場合に独自のクラスの例外を投げます。

**`--native` の実行ファイルで、すべてのインターフェースにバインドしたサーバーは 4 オクテットの
アドレスだけを受け付けます。** ソケットと同じです（[ソケット](#sockets)）。`getAddress()` は
`/0.0.0.0:8000` を返します。IPv6 のあるホストの JDK は `/[0:0:0:0:0:0:0:0]:8000` を返します。

## ソケット

**ソケットは、ターゲットが持つ TCP ソケットです。** `Socket` と `ServerSocket` は、
プログラム自身のソケットを通してホストのネットワークに届きます。ソケットを持つ
ターゲットは次のとおりです。

| ターゲット | ビルド | ソケット |
|---|---|---|
| インタプリタ、JVM | `rontolisp App.java`、`-o App.class` | JDK のソケット |
| WASM コンポーネント | `-o app.wasm --component`。`wasmtime run -S inherit-network=y` で実行します | `wasi:sockets`。名前の解決には `-S allow-ip-name-lookup=y` が要ります |
| ネイティブ実行ファイル | `--native` | 実行ファイル自身のソケット |
| `--no-wasi` のモジュール（Cloudflare Worker） | `-o worker.wasm --no-wasi --host-sockets` | ホストの `connect()`。`--emit-js-glue` が書くグルーを通ります |

素の Preview 1 モジュールにはネットワークがありません。プログラムが最初のソケットを
使うところで、`--component` と `--native` を示す `SocketException` を投げます。
ブラウザでも、最初のソケットで例外を投げます。`--host-sockets` を付けずにビルドした
`--no-wasi` のモジュールも同じで、例外のメッセージがこのフラグを示します。

**`--no-wasi` のモジュールのソケットは接続しかできず、リクエストと一緒に終わります。**
ホストは `cloudflare:sockets` の `connect()` で、待ち受けの機能を持ちません。そのため
`ServerSocket` と `bind` は `BindException` を投げます。接続に失敗すると、理由が何であっても
（名前が見つからない場合も含めて）、ホストのメッセージを持つ `ConnectException` になります。
ホストがローカル側のアドレスを返さない場合、`getLocalPort` は 0 を、`getLocalAddress` は
ワイルドカードアドレスを返します。生成された `worker()` の下では、開いたままのソケットは、
それを開いたリクエストと一緒に終わります。そのソケットを次に使うと
`SocketException: Socket closed: the request that opened it has ended` を投げます。
`main` の実行中はソケットを待てず、そこでインスタンスが終了します。`--host-timer` も付けて
ビルドすると、`main` の中でもソケットを待てます。`main` が作ったソケットは、最初のリクエストと
一緒に終わります。

**名前は、ソケットが接続、バインドまたは待ち受けをするときに解決します**
（`InetSocketAddress` は[名前](#names)を参照）。`createUnresolved` で
作ったアドレスは、JDK と同じく、そこで `UnknownHostException` になります。

**接続したソケットのオプションはホストのものです。** `TCP_NODELAY`、`SO_KEEPALIVE`、
`SO_LINGER`、`SO_OOBINLINE`、`IP_TOS`（`setTcpNoDelay`、`setKeepAlive`、`setSoLinger`、
`setOOBInline`、`setTrafficClass`、または `StandardSocketOptions` を渡す `setOption`）は、
接続の前に設定したものは接続したときに、接続の後に設定したものはすぐに、ホストのソケットに
設定します。取得するメソッドは設定した値を返します。`sendUrgentData` は、そのバイトを
ホストの緊急データとして送ります。コンポーネントのホストにあるのは、このうち
`SO_KEEPALIVE` だけです。ほかのオプションは値を保持してそのまま返し、`sendUrgentData` は
`SocketException` を投げます。`connect` の時間の上限、`setSoTimeout` の読み込みの期限、
サーバーソケットの `accept` の期限、`shutdownInput` と `shutdownOutput` は、どの
ターゲットでもホストのものです。

**値を保持して返すだけのオプションもあります。** バッファのサイズ（設定するまでは 8192 と
65536。JDK はホストの値を返します）、`SO_REUSEADDR` と `SO_REUSEPORT`、サーバーソケットの
`IP_TOS` です。サーバーソケットが受け付けた接続は、サーバーソケットの `SO_REUSEADDR` と
受信バッファのサイズを持ちます。`setTrafficClass` は下位 2 ビットを落とします。Linux の
JDK と同じ値です。`supportedOptions()` は、JDK と同じ標準のオプションを持ちます。
`jdk.net.ExtendedSocketOptions` と `IP_MULTICAST_IF` はサブセットにありません。

**時間の上限またはクローズで終わった接続は、コンポーネントのホストでは続きます。**
ホスト自身の接続が終わるまでです。`wasi:sockets` はソケットを接続に貸し出すため、
ホストのソケットはそのときに解放されます。JDK はすぐに閉じます。

**届いたバイト数は、ストリームが数えます。** `available()` は、ストリームがホストから
受け取ってまだ渡していないバイト数を返します。それがなければ、待たずに受け取れるバイト数を
最大 8 KiB まで返します。

**ホストの理由はホストの言葉です。** 拒否された接続は `ConnectException`、失敗した
バインドは `BindException`、期限を過ぎた読み込み、接続、`accept` は
`SocketTimeoutException`、見つからない名前は `UnknownHostException` になります。使用中の
アドレス、どのインターフェースも持たないアドレス、相手がリセットした接続のメッセージは JDK と
同じです。それ以外の失敗のメッセージはホストのもので、コンポーネントではエラーコードを
オペレーティングシステムの言葉にしたものです。コンポーネントは、相手がリセットした接続をストリームの終わりとして読みます。

**ソケットを待つスレッドの間も、ほかのスレッドは進みます。** スタックが 1 つの
ターゲットでも同じです（[スレッド](#threads)）。`--native` 実行ファイルとコンポーネントでは、
接続、`accept`、読み込みは、それぞれの時間の上限までスレッドの待ちになります。どのスレッドも
進めないとき、`--native` 実行ファイルは、スレッドが待つソケットと時刻、
`com.sun.net.httpserver` のサーバーの次のリクエストを、ホストで一度に待ちます。
`--optimize=closed` のコンポーネントでは、スレッドはその場でソケットを待ち、そのスレッドが
開始したスレッドが先に動きます。1 つのスレッドが接続し、書き込み、読み込むデータベース接続は、
JDK と同じように動きます。ソケットを通して互いを待つ 2 つのスレッド（プログラム自身のサーバーと
そのクライアント、読み込むスレッドとその相手に書き込むスレッド）は、メッセージを出して
プログラムを終わらせます
（[関数の途中でスレッドを切り替えない](../compiling/wasm.md#no-thread-switch-inside-a-function---optimizeclosed)）。

**読み込みは、届いたものをホストの読み込み 1 回で受け取ります。** JDK と同じです。
1 MiB を 8 KiB の配列で読む時間は、`--native` 実行ファイルとコンポーネントで約 40 ミリ秒、
JVM で 0.2 秒です。JDK では数ミリ秒です。

**次のものはありません。** 名前を示して拒否します。`getChannel`、`Proxy` を取る
`Socket`、`SSLSocket` と `javax.net.ssl`、`DatagramSocket` です。

## 名前

**アドレスは 4 オクテットか 16 オクテットです。** `InetAddress.getByName` は、数値で書いた
アドレスを JDK と同じように読み、`Inet4Address` か `Inet6Address` を返します。4 オクテットは
1 個から 4 個の 10 進数で書き、16 オクテットは RFC 4291 の形式で書きます。16 オクテットは
角括弧で囲んでもよく、番号によるスコープを付けられます。4 オクテットのアドレスを対応付けた
16 オクテットは、4 オクテットのアドレスになります。C の `inet_aton` が読み、JDK が読まない
テキスト（`0x7f.1`）は、JDK と同じく、名前を引く前に拒否します。インターフェイスの名前による
スコープは `no such interface` で拒否します。JDK はホストのインターフェイスの名前を受け付けますが、
ここではインターフェイスを調べません。

**名前は、ホストのリゾルバーに問い合わせます。** 対象はインタープリター、JVM、
コンポーネント、`--native` 実行ファイルです。`getByName` と `getAllByName` は名前の
アドレスを返し、4 オクテットのアドレスを先に並べます。`getHostName` と
`getCanonicalHostName` はアドレスの名前を返し、名前がなければ数値を返します。
`getLocalHost` は、ホスト自身の名前を引いた結果です。コンポーネントは
`wasi:sockets/ip-name-lookup` に問い合わせます。wasmtime は `-S allow-ip-name-lookup=y` の
もとで答え、それがなければ `localhost` 以外の名前はすべて `UnknownHostException` になります。
コンポーネントには逆引きがないので、アドレスの名前は数値になります。ホストの名前も
伝えられないので、`getLocalHost` は `UnknownHostException` を投げます。ソケットを開かずに
サービスを提供するコンポーネントは名前を引かず、`wasi:sockets` を何もインポートしません。
`wasmtime serve` が `wasi:sockets` を提供するのは、`-S cli=y` を付けたときだけだからです。
プレーンな Preview 1 モジュールと `--no-wasi` モジュールにはリゾルバーがありません。
そこでは名前は `UnknownHostException` になり、`getLocalHost` も同じ例外を投げます。
どのターゲットでも、リゾルバーが `localhost` を知らなければ、JDK と同じくループバック
アドレスを返します。

**見つからない名前のメッセージは、ホストの言葉です。** インタープリターと JVM では JDK の
言葉です。`--native` 実行ファイルでは C ライブラリの言葉で、Linux では、アドレスのない名前と
答えないリゾルバーの言葉を、Linux の JDK と同じく glibc の言葉にします。コンポーネントでは、
エラーコードを glibc の言葉にしたものです。JDK 25 は、`getLocalHost` が投げる
`UnknownHostException` のメッセージで、ホストの名前の前にオブジェクトの名前を置きます。
`--native` 実行ファイルのメッセージは、名前と理由です。

**名前で作った `InetSocketAddress` は未解決のままです。** ソケットがそのアドレスで接続または
バインドするときに、名前を解決します。JDK は、アドレスを作るときに名前を解決します。作った時点で
アドレスを持つのは、`localhost` と数値で書いたアドレスだけです。

**16 オクテットのアドレスでも、ソケットは接続、バインド、待ち受けができます。** 対象は
インタープリター、JVM、コンポーネント、`--native` 実行ファイルです。すべてのインターフェイスで
待ち受けるサーバーソケットが 16 オクテットの接続を受け付けるのは、インタープリターと JVM
だけです。コンポーネントと `--native` 実行ファイルは、4 オクテットのすべてのインターフェイスに
バインドします。

## ダイジェストと鍵

**アルゴリズムは JDK にあるダイジェストのすべてです。** `MessageDigest` は MD5、MD2、
SHA-1、SHA-224、SHA-256、SHA-384、SHA-512、SHA-512/224、SHA-512/256、SHA3-224、SHA3-256、
SHA3-384、SHA3-512、SHAKE128-256、SHAKE256-512 を、`Mac` は MD2 と SHAKE 以外のそれぞれの
HMAC を、`SecretKeyFactory` は SHA-1 と SHA-2 ファミリーの HMAC による PBKDF2 を持ちます。
名前と別名は、JDK が受け付けるものをすべて受け付けます。JDK にあってサブセットにないもの
（PBE の `Mac`、`SslMacMD5` と `SslMacSHA1`、DES、DESede、PBE のファクトリ）は、
プログラムに書かれた名前を示して拒否します。プログラムの実行時に計算した名前には、JDK と
同じ `NoSuchAlgorithmException` を投げます。

**`SecureRandom` の値は、どの名前でもホストのエントロピーから取ります。** シードは
受け取りますが、何も加えません。そのため、ある `SecureRandom` が別の `SecureRandom` と
同じ値の並びを返すことはありません。JDK の `SHA1PRNG` は、最初の値を返す前に同じシードを
与えると、同じ並びを返します。

**クラスはサブセット自身のものです。** ダイジェストのクラスはサブセットのクラスです
（JDK の `java.security.MessageDigest$Delegate$CloneableDelegate` に対して、
`rontolisp.internal.Sha256` など）。導出した鍵のクラスも同様です。`SecretKeySpec.hashCode`
と導出した鍵の `hashCode` はサブセット独自の値で、等しい鍵では同じ値になります。
ファクトリがプログラム自身の鍵を読む途中で起きた `NullPointerException` にはメッセージが
ありません。

**プロバイダは JDK のもので、サブセットのサービスを持ちます。** `Security` は、JDK が
インストールする 12 のプロバイダを、その名前、バージョン（`25`）、説明とともに返します。
`SUN` はダイジェストと `SecureRandom` を、`SunJCE` は `Mac` と PBKDF2 のファクトリを持ち、
それぞれに JDK のプロバイダと同じ名前、別名、属性を付けます。ほかのプロバイダはサービスを
持ちません。サービスのクラスはサブセットのクラスです（`rontolisp.internal.Sha256`、
`java.security.SecureRandom`、`javax.crypto.Mac`）。パラメータを取る DRBG のクラスも同様です
（`java.security.SecureRandom$Drbg`）。`getInstance` が作るものはサブセット自身の表に
従います。プログラムが `SUN` にエントリを加えたり取り除いたりすると、プロバイダの答えは
変わりますが、`getInstance` が作るものは変わりません。JDK ではそれに従います。

**プログラム自身のプロバイダ** は、加えたエントリを持ち、エントリが示すサービスを返します。
そのプロバイダのサービスを `getInstance` で求めると、JDK がクラスを見つけられないときと同じ
`NoSuchAlgorithmException` を投げます。サブセットは名前からクラスを作らないためです。

**DRBG はパラメータを保持し、値の生成と再シードをそれに照らして確かめます。** 保持するのは
強度（112、128、192、256 ビット）と予測耐性の有無です。値はどれもホストのエントロピーから
取ります。パーソナライゼーション文字列と追加入力は何も加えません。`getInstance` で
パラメータを受け付けない生成器を求めたときの例外は、JDK が自身の実装クラスを示すところで、
サブセットのクラス `java.security.SecureRandom` を示します。原因は `SHA1PRNG` でも
`IllegalArgumentException` です。JDK では `NoSuchMethodException` です。

**次のものはありません。** 名前を示して拒否します。`Security.addProvider`、
`insertProviderAt`、`removeProvider` とセキュリティプロパティ、
`Provider.Service.newInstance`、`MacSpi`、`SecretKeyFactorySpi`、`SecureRandomSpi` です。

## 暦とタイムゾーン

**既定のゾーンはホストのゾーンで、それを求めるプログラムはすべての地域を持ちます。**
`TimeZone.getDefault`、`Calendar.getInstance()`、`new GregorianCalendar()` は、Linux 上の JDK と
同じようにゾーンを読みます。`TZ` から先頭のコロンを除いたもの、なければリンク `/etc/localtime`
が指すゾーンファイルです。地域と 3 文字の ID はそのまま、カスタム ID は正規化した形、
POSIX の文字列（`JST-9`、`EST5EDT,M3.2.0,M11.1.0`）はオフセットのカスタム ID、ほかの名前は
`GMT` になります。ゾーンの名前はプログラムが動くところでホストが決めるため、そうしたプログラムは
tz データベースのすべての地域を持ちます。`.wasm` では一つの地域より 60 KB ほど大きくなります。
`.wasm` は、ホストが渡したときに `TZ` を、`/etc` を許されたときにリンクを読み、どちらもなければ
ゾーンは `GMT` です。`--no-wasi` でコンパイルしたモジュールはどちらも読めないため、ゾーンは常に
`GMT` で、そのために地域を持つことはありません。プロパティ `user.timezone` は読みません（プログラムはシステムプロパティを
設定しません）。異なる点: ファイルのパスである `TZ` と `posix/` で始まる `TZ` は `GMT` です
（JDK はそのファイルの現在のオフセット、あるいは接頭辞のあとの地域を読みます）。
`TimeZone.setDefault` で設定したゾーンは、それ以降、既定のゾーンを使うすべての処理で使います。
`java.time` と `Date` のテキストも含みます。

**JDK の答えに規則が見つからなかったところは拒否します。** `UnsupportedOperationException`
を投げるのは次のものです。オフセットが変わる地域に `setRawOffset` で別の標準のオフセットを
与えたあとのオフセット（オフセットが一つのゾーンは新しい値を取ります）。`long` が表せる最後の
3 年間の地域のオフセットと `SimpleTimeZone` の夏時間。1600 年より前の時点、時点と夏時間の
変わり目がともに一つの年明けから標準のオフセットの大きさと夏時間の幅の和の内にあるとき、
`WALL_TIME`、`STANDARD_TIME`、`UTC_TIME` 以外の時刻の形を持つときの `SimpleTimeZone` の夏時間。
`GregorianCalendar.roll` のうち、1583 年より前の `WEEK_OF_MONTH`、1582 年より前と、ほかの年が
番号を付ける週の日の `WEEK_OF_YEAR`、1582 年に始まる週にある 1583 年の日の `DAY_OF_WEEK`、時刻のフィールドを時計が飛ばす時刻へその変更のあとから動かすもの。
-306783378 より小さい `DAY_OF_WEEK_IN_MONTH`。1 から 7 の外にある週の最初の曜日と最初の週の
最小日数。`getTimeZone` と `SimpleTimeZone` が作るゾーンの、紀元と日付と時刻を取る
`TimeZone.getOffset`。`GregorianCalendar.getActualMaximum` のうち、`YEAR`、西暦 1 年より前の週の
フィールド、1582 年の `WEEK_OF_MONTH`。JDK が別の暦を返すロケール（`th-TH`、`gregory` 以外の
`-u-ca-` キーワードを持つもの）の `Calendar.getInstance`。
時点のフィールドを拒否するときは、それを必要とする `get` か `set` が例外を投げます。時点だけを
読む暦はそのまま動きます。

**`SimpleTimeZone` は初めて問われたゾーンとして答えます。** JDK の答えは、同じゾーン、あるいは
複製の元のゾーンが前に何を問われたかで変わることがあります（夏時間の始まりと終わりの順が年に
よって入れ替わる予定など）。

**暦とゾーンの `toString` は `Object` のものです。** ハッシュコードは独自の数値で、等しい
オブジェクトどうしで等しくなります。

**`getTime()` はすべてのフィールドを計算します。** そのあとの `isSet` はどのフィールドでも `true` で、
`clear(int)` はほかのフィールドを計算した値のまま残します。JDK では、`getTime()` は時点だけを計算し、
設定されているのはプログラムが設定したフィールドだけです。

**寛容でない暦は、JDK が拒否するものを JDK と同じ言葉で拒否します。** 例外は次の 2 つで、
`UnsupportedOperationException` を投げます。月の週で指した 1582 年 10 月の日と、西暦 1 年より前の
週の日付（`setWeekDate`）です。西暦 1 年より前の日付の `getWeekYear` と `getWeeksInWeekYear` は、
寛容な暦でも同じように拒否します。その範囲の JDK の週の年には規則が見つかりませんでした。

**`SimpleDateFormat` が地域の名前（`z`）を書くのは、プログラム自身のソースがパターンを渡すとき
です。** `PDT`、`Pacific Daylight Time`、独自の名前を持つ `SimpleTimeZone` の `GMT-07:00` を JDK と
同じに書くのは、次のどちらかに当てはまるプログラムです。自身のソースが、`z` を含むパターンか
スタイル、または実行時に計算するパターン（`MessageFormat` のものも含みます）を渡すプログラム。
別のクラスのために名前を持っているプログラム（`DateTimeFormatter` の `z`、`Calendar` の `%tZ`）。
地域の名前はモジュールの 11 KB を占めます。Spring や Jackson が RFC 1123 の日付を読むときのように、
使うライブラリだけが `z` を含むパターンを渡すプログラムでは、`z` は `UTC`、`GMT`、それぞれの完全な名前、ID が示すオフセット
（`GMT+09:00`、`Etc/GMT+5`）を書き、ほかのゾーンでは `UnsupportedOperationException` を投げます。
文字 `Z` と `X` は、どのゾーンでもオフセットを書きます。

**`SimpleDateFormat` が読むゾーンの名前は、UTC と GMT のものだけです。** 読むのは、オフセットが
続く、または続かない `GMT`、オフセット、`UTC`、2 つの完全な名前です。地域の名前（`PST`、`Japan
Standard Time`、イギリスのロケールでロンドンの時刻を指す `Greenwich Mean Time`）は読まず、ほかの
テキストと同じく読み取りに失敗します。JDK は、名前をまず既定のゾーンの名前から探します（既定のゾーンが `Etc/UTC` なら、
`UTC` を `Etc/UTC` として読みます）。ここでは既定のゾーンを見ません。

**`SimpleDateFormat` の数値は、書式が自分で書いて読みます。** 書き方と読み方は、作られたときの
数値書式（桁区切りのない整数の書式で、どの文字体系の数字も読みます）と同じです。ただし、数値として
読むのはマイナス記号と数字だけです。JDK は `NaN`、`∞`、指数（`1E3` は 1000）も数値として読みます。
`setNumberFormat` は名前を示して拒否し、`getNumberFormat` が返した書式への変更には従いません。
protected の `numberFormat` は、プログラムのどこかが `getNumberFormat` を呼ぶときに設定されます。
語は記号（`DateFormatSymbols`）のものを使い、プログラム独自の暦の `getDisplayName` は呼びません。

**日付の書式にないもの。** 名前を示して拒否するのは、西暦 1 年より前の日付の週の年（文字 `Y`）を
書くことと、`DateFormatSymbols.getZoneStrings`、`setZoneStrings` です。
`DateFormat.Field` と `formatToCharacterIterator` はありません。`getAvailableLocales` は、
ライブラリがテキストを書く 5 つのロケールを返します。`DateFormatSymbols.hashCode` は rontolisp
独自の数値です。

**次のものはありません。** 名前を示して拒否します。`getDisplayName` と `getDisplayNames`、
`setGregorianChange`、`GregorianCalendar.from`。`TimeZone.getAvailableIDs`、`getDisplayName`。
`Date` の `parse`、`toLocaleString`、`toGMTString` と、文字列を取るコンストラクター。

## JDBC

**ドライバーはプログラムのものです。** `DriverManager` は登録されたドライバーを登録順に
持ちます。最初の検索（URL を取る `getConnection`、`getDriver`、`getDrivers`、`drivers`）の
ときに、JDK と同じく、プログラムの `META-INF/services/java.sql.Driver` が挙げるドライバーを
作ります。ドライバーはクラスの初期化で自分を登録します。作れないドライバーがあると、そこで
作るのをやめ、何も報告しません。システムプロパティ `jdbc.drivers` は読みません
（`System.getProperty` はこのキーを知りません）。サブセットにドライバーは付属しません。

**ログライターに書くトレースにはフレームがありません。** `DriverManager` にログライターが
あるあいだ、検索は JDK と同じ行を書き、`SQLException` は作られたときにトレースを書きます。
トレースは、JDK が書く行から `at` の行と `... n more` を除いたものです。

**次のものはありません。** 名前を示して拒否します。`javax.sql.RowSet` と `javax.sql.rowset` の
パッケージ、`javax.naming` の `InitialContext`、`CompositeName`、`CompoundName`、ほかのパッケージ、
`NamingException.appendRemainingComponent`（`CompositeName` を作ります）です。

## ロギング

**レコードを作った場所は、呼び出しが伝えます。** JDK はロガーを呼んだクラスとメソッドを
スタックから探します。サブセットでは、レコードを作る `Logger` のメソッドやレコードを渡す
`Logger` のメソッドを呼ぶたびに、呼び出し側のクラスとメソッドを伝えます。メソッドの名前は
コンパイラが付ける名前です（`<init>`、`<clinit>`、`lambda$main$0`）。このため、2 つの違いが
あります。メソッド参照を通した呼び出し（`list.forEach(log::info)`）は何も伝えないので、
`SimpleFormatter` は、JDK が参照を呼んだフレームを書くところにロガーの名前を書きます。
ラムダの番号は、それより前のラムダ、`super::` の参照（`Outer.super::` も含みます）、配列の
コンストラクター（`String[]::new`）を数えます。コンパイラはメソッドを作るほかのメソッド参照（可変長引数の
メソッド、内部クラスのコンストラクター、配列の `clone`）も数えるので、そうした参照より後の
ラムダの番号は 1 つ小さくなります。SLF4J のロガーや、そのフルーエント API のビルダーの
`log` の呼び出しも同じように伝え、SLF4J 自身のクラスは何も伝えません。そのため、レコードには
SLF4J を呼んだフレームが入ります。JDK では、`java.util.logging` へのバインディングがこの
フレームをスタックから探します（[ログ](logging.md)）。Commons Logging の `Log` の呼び出し
（`trace` から `fatal`）も同じように伝え、Commons Logging のクラスは何も伝えません。その
`Jdk14Logger` は、スタックから求めたメソッドを `Logger.logp` に渡しますが、サブセットでは
そのメソッドは呼び出しが伝えたものになります。

**設定は既定の設定で、プログラムが変更します。** ルートロガーは `INFO` で、標準エラーに書く
`ConsoleHandler` を持ちます。この `ConsoleHandler` は、ルートのハンドラーが最初に求められた
ときに作られます。設定ファイルは読みません。どのターゲットにもシステムプロパティ
`java.util.logging.config.file` がないためです。`LogManager.getProperty` は既定の設定の
`handlers`、`.level`、`ConsoleHandler` の `level` と `formatter` を返し、
`readConfiguration()` はその設定に戻します。`SimpleFormatter` は既定の書式で書きます。
`--wasi-logging` を付けたビルドでは、ルートのハンドラーは JDK にないハンドラーになり、
レコードをホストのログへ渡します（[ホストのログ](logging.md#the-hosts-log)）。
`getProperty("handlers")` はこのハンドラーの名前を返します。

**読み込んだ設定が名前で指すクラスは、到達可能性メタデータから見つけます。**
`LogManager.readConfiguration(InputStream)` は、各キーを JDK 25 と同じに扱います。扱うキーは、
ロガーのレベル（`<logger>.level`、ルートは `.level`）、`handlers` と `<logger>.handlers`、
`<logger>.useParentHandlers`、そして `ConsoleHandler` と `StreamHandler` が自身のクラス名の
下で読む `level`、`filter`、`formatter`、`encoding` です。
`java.util.logging.ConsoleHandler`、`StreamHandler`、`SimpleFormatter` は名前から作ります。
キーが指すそれ以外のクラスは、
[到達可能性メタデータ](index.md#reflection-from-reachability-metadata)が引数なしの
コンストラクターとともに登録している場合に作ります。これはネイティブイメージと同じです。
登録がなければ、JDK なら読み込めるクラスも、見つからないクラスとして扱います。ハンドラーの
場合は標準エラーに報告し、フォーマッターとフィルターの場合はハンドラーの既定のままにします。
これは、JDK が見つからない名前を扱うときと同じです。作れなかったハンドラーとともに報告する
例外の文言は、サブセット独自のものです。`config` キーは読みません。`--wasi-logging` を
付けたビルドでは、`handlers` が `java.util.logging.ConsoleHandler` を挙げた位置にホストの
ハンドラーを作り、設定がコンソールのハンドラーに与えるレベルを設定します。

**ロガーは保持されます。** JDK は、どこからも参照されないロガーを、設定したレベルごと回収する
ことがあります。サブセットでは、名前を持つロガーはプログラムの終わりまで残ります。
`LogRecord.getLongThreadID` はスレッドの `threadId()` で、rontolisp 独自の番号です
（[スレッド](#threads)）。

**次のものはありません。** 名前を示して拒否します。リソースバンドル
（`Logger.getLogger(String, String)`、`logrb`、`setResourceBundle`。バンドル名を渡した
`Logger` のサブクラスは `UnsupportedOperationException` を投げます）、
`updateConfiguration`、`FileHandler`、`SocketHandler`、`MemoryHandler`、`XMLFormatter`、
`LoggingPermission` です。書式の型を持つメッセージの
パラメータは `MessageFormat` が書きます。`{0,number}`、`{0,choice,...}`、`{0,date}`、`{0,time}` は
JDK と同じに書き、`MessageFormat` にまだない型（`{0,list}`）は `UnsupportedOperationException` を
投げ、ハンドラーはそれを `ErrorManager` で報告します。

**Commons Logging が `Jdk14Logger` を見つけるのは、到達可能性メタデータが宣言している
場合だけです**（[ログ](logging.md#commons-logging)）。宣言がなく、SLF4J もなければ、
`LogFactory.getLog` は `LogConfigurationException: No suitable Log implementation` を
投げます。JDK はこのクラスをクラスパスから見つけます。

## JavaBeans

**イントロスペクションと AWT はありません。** `Introspector` にあるのは `decapitalize` と
キャッシュの破棄だけです。`getBeanInfo`、`BeanInfo` クラスの検索パス、`PropertyEditorManager`、
`Beans` はありません。`PropertyDescriptor` は、Spring のバインディングと同じく、Bean のクラスと
メソッド名、またはメソッドから作ります。AWT のクラスを受け取る・返すメンバー
（`PropertyEditor.paintValue` と `getCustomEditor`、`BeanInfo.getIcon`、`SimpleBeanInfo.loadImage`）
はありません。`EventSetDescriptor` はメソッドかその記述子から作るものだけで、名前からメソッドを
探して作るものはありません。

**`IndexedPropertyDescriptor` が自分の getter を呼ぶ順序は JDK と異なります。** プログラムの
クラスが `getIndexedReadMethod` などの getter をオーバーライドしていると、記述子は検査に必要な
ときにそれを呼びます。呼ぶ順序と回数は JDK と異なりますが、返す結果は同じです。

## 通貨

**`Currency` はロケールを持ちません。** `getInstance(Locale)`、`getSymbol`、`getDisplayName`、
`availableCurrencies` はありません。コードの拒否のメッセージは JDK と同じですが、長さは UTF-16
の単位で数えます。BMP の外の文字を含むコードの長さは JDK と異なります。

## 拒否される構文

どれも、構文の名前と位置を示すエラーになります。ソースパスのライブラリの中では、サブセットに
無い JDK のクラスやメンバーを参照する文はエラーではなく警告になり、実行された時点で例外を
投げます（[サードパーティのライブラリを使う](index.md#using-a-third-party-library)）。

- リフレクション。`java.lang.invoke` のうち
  [JDK のクラス](classes.md)にないもの（`VarHandle`、`MethodHandles` のコンビネーター、
  `findGetter` などフィールドのハンドル、`Lookup.in`）。
- `long`、`float`、`double`、`boolean` に対する `switch`。
- `java.util.concurrent` のうち、[使える JDK のクラス](classes.md)の表にないもの。
- [使える JDK のクラス](classes.md)の表にない JDK のクラスとメンバー。リフレクション、
  [ファイル](#files)と[暦とタイムゾーン](#calendars-and-time-zones)に挙げたものなどです。
  `java.net` では、`URI`、`URL`、アドレス、[ソケット](#sockets)、
  [HTTP クライアント](#the-http-client)以外のすべてが該当します。
  `HttpURLConnection`、`DatagramSocket`、[ソケット](#sockets)に挙げたものです。
