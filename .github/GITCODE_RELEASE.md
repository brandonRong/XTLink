# 将 GitHub 发行版同步到 GitCode

在 [GitHub Releases](https://github.com/brandonRong/XTLink/releases) 先上传全部附件，再发布。发布正式版、预发布版或编辑已发布的版本时，[Sync releases to GitCode](https://github.com/brandonRong/XTLink/actions/workflows/gitcode-release.yml) 会处理这个标签。工作流只读取公开发行版，草稿、Issue 和应用日志不参与同步。

## 首次授权与续期

1. 保持 [GitCode Pull 镜像](https://gitcode.com/brandonRong/XTLink/setting/mirror) 从 GitHub 拉取分支和标签，关闭强制覆盖分叉分支。
2. 在 [GitCode 访问令牌](https://gitcode.com/setting/token-classic/create) 中选择个人空间和「指定项目」，限制到需要同步的目标项目。为「查看、创建、更新你的项目」开启读写，关闭其他权限，包括删除项目。选择适当的到期日。
3. 在本仓库 [Settings → Secrets and variables → Actions](https://github.com/brandonRong/XTLink/settings/secrets/actions) 添加或更新仓库 Secret `GITCODE_TOKEN`。只在 Secret 输入框粘贴令牌。工作流使用 GitHub 自动提供的只读凭据访问 GitHub。
4. 在 Actions 中选上面的工作流，点 **Run workflow**，选择 `main`，输入两边已有的标签并选择 `check-access`。它申请一次临时上传地址并校验实际附件，不上传测试文件，也不修改版本说明。

## 运行与补传

- `verify` 为默认手动模式。核对标签和全部已上传附件的 SHA-256，无需 GitCode 令牌。此模式允许两个平台的发行说明有差异。
- `sync` 使用与自动发布相同的流程。它同步标题、说明和发布状态，将本项目的 GitHub 版本下载链接改为 GitCode 链接，并逐个复制所有已上传的附件。请仅对确实要同步的标签使用，已有的对应版本说明可能被更新。
- GitCode 自动生成的源码压缩包由平台管理。已存在且一致的附件直接复用。同名异内容时工作流报错，原件保留。建议为更改过的文件发布新版本。删除源文件或撤回版本不会删除 GitCode 上的文件。
- 两边标签必须指向同一提交。自动同步最多等待 3 小时。如果仍未同步，先在 GitCode 的镜像设置中手动拉取，再运行 `sync`。超过 10 分钟仍处于 `starter` 的 GitHub 上传占位记录会有警告，且不会作为可下载文件处理。
- 若在发版后单独追加附件，或者由另一个工作流使用 `GITHUB_TOKEN` 发版，GitHub 可能不会触发新的 Release 事件。请对该标签运行 `sync`。需要同步旧标签时也可使用这个入口。

[GitCode 发行版](https://gitcode.com/brandonRong/XTLink/releases) · [发布事件](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#release) · [GitCode 创建发行版](https://docs.gitcode.com/docs/apis/post-api-v-5-repos-owner-repo-releases/) · [GitCode 附件上传](https://docs.gitcode.com/docs/apis/get-api-v-5-repos-owner-repo-releases-tag-upload-url/)
