@echo off
chcp 936 >nul
setlocal EnableExtensions
cd /d "%~dp0"

rem ============================================================
rem  一键推送并触发 GitHub Actions 自动构建
rem  默认仓库名：wxcj（可传 用户名/其他仓库名 覆盖）
rem
rem  用法：
rem    upload.bat 用户名            走 HTTPS，推到 用户名/wxcj
rem    upload.bat 用户名 -ssh       走 SSH（443 被拦时用这个）
rem    upload.bat 用户名 -force     没有改动也强制触发一次构建
rem    upload.bat 用户名/仓库名     推到指定仓库
rem
rem  git 查找顺序：
rem    PATH -> 本工作区 _tools\MinGit -> Program Files -> LocalAppData -> E:\rec\tools\MinGit
rem
rem  代理：若设置了环境变量 HTTPS_PROXY，HTTPS 推送会自动带上
rem ============================================================

set "REPO=%~1"
set "FLAG=%~2"
set "REPO_NAME=wxcj"
set "FORCE="
set "USE_SSH="
if /i "%FLAG%"=="-force" set "FORCE=-force"
if /i "%FLAG%"=="-ssh" set "USE_SSH=1"

where git >nul 2>nul
if not errorlevel 1 goto :git_ok
if exist "%~dp0..\_tools\MinGit\cmd\git.exe" (
    set "PATH=%~dp0..\_tools\MinGit\cmd;%PATH%"
    goto :git_ok
)
if exist "%ProgramFiles%\Git\cmd\git.exe" (
    set "PATH=%ProgramFiles%\Git\cmd;%PATH%"
    goto :git_ok
)
if exist "%LocalAppData%\Programs\Git\cmd\git.exe" (
    set "PATH=%LocalAppData%\Programs\Git\cmd;%PATH%"
    goto :git_ok
)
if exist "E:\rec\tools\MinGit\cmd\git.exe" (
    set "PATH=E:\rec\tools\MinGit\cmd;%PATH%"
    goto :git_ok
)
goto :nogit
:git_ok

if defined HTTPS_PROXY (
    echo [*] 检测到 HTTPS_PROXY=%HTTPS_PROXY%，HTTPS 推送会走这个代理
)

if exist ".git" goto :repo_ok
echo [*] 初始化 git 仓库（main）...
git init -b main >nul 2>nul
if errorlevel 1 git init >nul
:repo_ok

git config user.email >nul 2>nul
if errorlevel 1 goto :set_identity
goto :identity_ok
:set_identity
git config user.email "upload@users.noreply.github.com"
git config user.name "upload-script"
echo [*] 已写入本仓库提交身份（不影响全局配置）
:identity_ok

echo [*] 收集改动...
git add -A

git diff --cached --quiet
if errorlevel 1 goto :commit

if "%FORCE%"=="-force" goto :empty_commit
echo [*] 没有新改动，跳过提交（加 -force 可强制触发构建）
goto :remote

:empty_commit
git commit --allow-empty -m "ci rebuild" >nul
echo [+] 已生成空提交
goto :remote

:commit
git commit -m "build" >nul
echo [+] 已提交
goto :remote

:remote
if not "%REPO%"=="" goto :have_repo
set /p REPO=请输入 GitHub 用户名（或 用户名/仓库名）:
:have_repo
if "%REPO%"=="" goto :no_repo

echo %REPO% | findstr /c:"/" >nul
if errorlevel 1 set "REPO=%REPO%/%REPO_NAME%"

set "URL=https://github.com/%REPO%.git"
if defined USE_SSH set "URL=git@github.com:%REPO%.git"

git remote get-url origin >nul 2>nul
if errorlevel 1 goto :add_remote
git remote set-url origin %URL%
goto :push

:add_remote
git remote add origin %URL%

:push
for /f "delims=" %%b in ('git rev-parse --abbrev-ref HEAD 2^>nul') do set "BRANCH=%%b"
if "%BRANCH%"=="" set "BRANCH=main"

set "PROXY="
if defined HTTPS_PROXY set "PROXY=-c http.proxy=%HTTPS_PROXY%"

echo [*] 推送到 %URL% （%BRANCH%）
git %PROXY% push -u origin %BRANCH% > "%TEMP%\git-push.log" 2>&1
if errorlevel 1 goto :push_diag
type "%TEMP%\git-push.log"

echo.
echo [+] 推送完成
echo     构建进度：https://github.com/%REPO%/actions
echo     下载 APK：对应的 run -^> Artifacts -^> WeChatAntiRecall-debug
echo.
pause
exit /b 0

:push_diag
echo.
echo [x] 推送失败，git 原始输出：
type "%TEMP%\git-push.log"
findstr /i /c:"publickey" /c:"Permission denied" "%TEMP%\git-push.log" >nul
if not errorlevel 1 goto :push_key
findstr /i /c:"Empty reply" /c:"Could not connect" /c:"Failed to connect" /c:"Could not resolve" /c:"timed out" /c:"Connection reset" /c:"Send failure" /c:"Recv failure" /c:"SSL" /c:"schannel" "%TEMP%\git-push.log" >nul
if not errorlevel 1 goto :push_net
goto :push_fail

:push_key
echo.
echo [x] SSH 已经连上 GitHub，但这台机器还没有被授权的 SSH key。
echo     设置一次就行：
echo       1) 生成密钥（提示路径时直接回车）：
echo          ssh-keygen -t ed25519 -C "wxcj"
echo       2) 复制公钥内容：
echo          type %USERPROFILE%\.ssh\id_ed25519.pub
echo       3) 打开 https://github.com/settings/keys 点 New SSH key，粘贴保存
echo       4) 重新运行： upload.bat 用户名 -ssh
echo.
pause
exit /b 1

:push_net
echo.
echo [x] 这是网络连不上 GitHub，不是账号或仓库的问题。
echo.
echo     1) 先改用 SSH（你这条网络 22 端口是通的）：
echo          upload.bat 用户名 -ssh
echo        需要先授权 SSH key，见下面的报错提示。
echo.
echo     2) 有代理但 git 没走代理（浏览器能开、这里不行）：
echo          set HTTPS_PROXY=http://127.0.0.1:7890
echo        端口按你代理软件改，然后重跑本脚本。
echo.
echo     3) 完全没开代理：先开代理/VPN，再重跑。
echo.
pause
exit /b 1

:nogit
echo [x] 没找到可用的 git。
echo.
echo     三种解决办法：
echo     1) 把 E:\rec\tools\MinGit 整个复制到 E:\插件\_tools\MinGit
echo     2) 打开 PowerShell 运行： winget install --id Git.Git -e
echo     3) 下载安装包： https://git-scm.com/download/win
echo.
pause
exit /b 1

:no_repo
echo [x] 没有输入仓库名，已取消。
echo.
pause
exit /b 1

:push_fail
echo.
echo [x] 推送失败。常见原因：
echo     1) 还没登录 GitHub（HTTPS 首次推送会弹浏览器，登录后重跑）
echo     2) 仓库 %REPO% 不存在或没有写权限
echo     3) 默认分支不是 %BRANCH%
echo     4) 仓库里已有 README 等文件：先 git pull --rebase origin %BRANCH% 再重跑
echo.
pause
exit /b 1
