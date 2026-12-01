# DEV.md

## 1. プロジェクト仕様書

医療システム MOD。失血・出血・心拍/心停止・除細動・点滴・担架・救助要請(/119 と救急ポータル)・医師カード権限・QTE・医療バッグを扱う。

- mod id: `medicalsystemcore` / パッケージ: `jp.houlab.mochidsuki.medicalsystemcore`

### リポジトリ構成
| ディレクトリ | 内容 |
|---|---|
| `forge/` | Forge 1.20.1 / Forge 47.4.6 / ForgeGradle 6 / Gradle 8.8 / Java 17 |
| `fabric/` | Fabric 26.2 / Loader 0.20.1 / Loom 1.19-SNAPSHOT / Fabric API 0.161.0+26.2 / Gradle 9.8.2 / Java 25 / splitEnvironmentSourceSets |
| `common/` | Minecraft 非依存の純 Java 17。計算ルールと設定。両ビルドが srcDir で直接取り込む。依存は Gson と SLF4J のみ。 |

Forge と Fabric は Gradle の要求が衝突するため独立したビルド。両方を維持する。

### ビルド
- Forge: `cd forge && ./gradlew compileJava --no-daemon -Dorg.gradle.java.home=C:/Users/dora2/.jdks/temurin-17.0.8.1`
  - ユーザーの `~/.gradle/gradle.properties` が他プロジェクト用に JDK 25 を指定しており、プロジェクトの gradle.properties より優先されるため、コマンドラインで JDK 17 を指定する。
- Fabric: `cd fabric && ./gradlew build --no-daemon`
- Fabric 起動: `cd fabric && ./gradlew runClient --no-daemon`

### 詳細資料
- [docs/bug-audit.md](docs/bug-audit.md) 確認済みバグ B01〜B63(重複あり)
- [docs/rules-inventory.md](docs/rules-inventory.md) ゲームルール計算の所在と設定 46 項目
- [docs/fabric-26.2-api-mapping.md](docs/fabric-26.2-api-mapping.md) Forge から Fabric 26.2 への対応表
- [docs/fabric-port-plan.md](docs/fabric-port-plan.md) Fabric 移植計画と確定事項

## 2. 現在の仕様

- 設定: Forge/Fabric とも `config/medicalsystemcore.json`(common の自前 JSON 実装、Gson)。ForgeConfigSpec は廃止済み。クライアントが参照する項目はログイン時にサーバーから同期。旧 `medicalsystemcore-server.toml` の値は手動移行。
- QTE 補正: 大成功 +20 / 成功 ±0 / 失敗は判定なし。補正値は設定項目にする。
- QTE 不正対策: サーバーが QTE 開始を記録し、結果は 1 回だけ受理。受理時に医師カード・距離・充電状態・患者の心停止を再検証する。成功判定はクライアント判定のまま(サーバー再計算はしない)。
- 蘇生成功後は HP 0.1・低血液量のまま(輸血・止血が必要。意図した仕様)。
- 救助要請はワールドのセーブデータに保存し、医師が対応済みの通報を削除できる。
- /119 に回数制限は付けない。
- /doctorcard revoke は失効した免許番号をワールドに保存し、権限確認で照合して無効化する。
- 心停止中でも奈落ダメージは通し、即死させる。
- 死亡時は医療データを引き継がない。End からの帰還では引き継ぐ。
- /kill は NORMAL なら心停止、心停止中なら死亡。

### 使い魔(Fabric 26.2 版のみ、ブランチ feat/familiar)
- 有効な医師カードを持っている間、新人医師を支える使い魔が常駐する。出現状態はサーバーが 10 tick ごとに判定し、attachment FAMILIAR_PRESENT で全クライアントへ同期(FamiliarManager)。不死身。
- 医療バッグと同じ 27 スロットの収納(attachment FAMILIAR_DATA、persistent + copyOnDeath。死んでも中身は残る)。スニーク + 右クリックで開く。インベントリ画面にヒント ON/OFF ボタン。
- 状況に応じたヒントを使い魔の吹き出しで出す(持ち主にだけ。FamiliarHintService → ClientboundFamiliarHintPacket → FamiliarBubble)。右クリックでページ送り。初回出現時に 1 度だけ挨拶(FamiliarData.welcomed)。ヒント表示中は持ち主の右前へ移動、それ以外は右後ろ・頭上をふわふわ追従(FamiliarMotion)。
- ヒントが出ていない時に右クリックすると乗れる。操作はハッピーガストと同じ(FamiliarMountEntity は HappyGhast の騎乗処理を写した LivingEntity、速度はダッシュ相当 約 5.6 ブロック/秒)。スニークで降りる。空中で降りるとそのまま落下する(ユーザー判断で現状維持)。乗っている間はヒントを出さない。乗り物は保存されず、ログアウト時に降ろして消す。サーバーはクライアントが送る乗車位置を「距離 6 ブロック以内・目から見えている・ブロックに埋まっていない」の 3 条件で検証し、満たさなければ乗せない。
- モデルは Blender の fairy_proto1_anim.blend を tools/blender/export_familiar.py で `fabric/src/main/resources/assets/medicalsystemcore/familiar/fairy.json` に書き出したもの。テクスチャはバニラのもの。クリップは idle / guide / appear / leave(24fps)。書き出し規則: あるクリップの範囲にキーが無いチャンネルは他クリップのキーを外挿せず休止値(回転 0・スケール 1)で書く。位置チャンネルにキーが無ければエラー。
- アニメーションと位置の時計はクライアントローカルの tick カウンタ(START_CLIENT_TICK で進む)。level の gameTime はサーバーの時刻同期と tick 途中の呼び出しで戻るため使わない(戻ると使い魔が定位置へスナップして右クリックが当たらなくなる不具合があった)。

### Fabric 版の Forge との意図的な挙動差
- 心停止中の無敵時はノックバックも無い(ALLOW_DAMAGE)。
- 意識不明中はエンティティ攻撃も止める(Forge より範囲が広い)。
- トーテム所持時はトーテムが心停止より優先。
- シングルプレイの一時停止中は QTE 等のタイマーも止まる。
- 点滴台の保存形式が変わり(Items)、Forge のワールドの点滴台の中身は引き継げない。
- 使用済みチューブが新品とスタックする。
- 壊れた SavedData(救助要請・失効リスト・発行台帳)は空で読み込み、上書き保存しない(エラーログを出す)。
- クライアント状態は切断時に加えて次の接続開始時(JOIN)にも消去。
- 担架の乗客の足元は姿勢によらず担架の Y −0.25(Forge と同じ)。
- CardReaderItem・ClientStretcherHandler・DebugOverlayHandler は移植していない。

## 3. 問題

docs/bug-audit.md の監査バグ(B01〜B63)は、B20(意図した仕様)と B30(TODO 6)を除き修正済み。Fabric 26.2 版は動作確認済み。Forge 側の修正(492a0e8〜68e0b19、f36ae70)と QTE UI 刷新(245fb14、除細動器モニター風 HUD)は実装済みだが、ユーザーの動作確認待ち。

### 既知の不具合(Forge 由来、両ローダー共通)
- StretcherBlock に ticker が無く、BlockEntity の tick が動かない。
- インベントリ満杯で意識不明になると、手持ちアイテムを失うことがある。

### 使い魔の既知の制限(Fabric 版)
- 使い魔が壁に埋まっていると右クリックできない。
- 医師カードを失ってから最大 0.5 秒(次の FAMILIAR_PRESENT 更新まで)、乗る要求やバッグ操作が通る(レビューで LOW 指摘、許容として据え置き)。
- 乗っている間の HUD に乗り物のハートが出る可能性、乗車時に持ち主が約 2 ブロック持ち上がる、ハッピーガストのカメラ距離・騎乗音は未移植(いずれも未対応)。
- 開発環境の注意: シングルプレイではホストのプレイヤーデータが level.dat に入るため、runClient で毎回プレイヤー名が変わっても前回のデータ(welcomed を含む)を引き継ぐ。挨拶を確認するには新しいワールドを作る。
- 使い魔部分の自動テストは無い。

## 4. TODO(順序付き)

1. Forge 修正セクションの動作確認(ユーザー)
2. 設定値をその場で変更できるコマンドと管理パネル(common の設定保管庫を使う)
3. ハードコードされた日本語文字列の i18n(両ローダー)
4. エフェクトアイコンの PNG(ユーザーが自作する)
5. rescue_tablet_base モデルのテクスチャ参照が #missing(Forge 由来の Blockbench モデル)
6. 未対応事項: 点滴の接続をディメンションをまたいで扱うか / QTE 中にチャンクがアンロードされた場合の放電 / PackColor 登録 / 意識不明中の移動禁止がクライアント側のみ(B30)
