@echo off
chcp 936 >nul
setlocal EnableExtensions
cd /d "%~dp0"

rem ============================================================
rem  一键推送并触发 GitHub Actions 自动构建
rem  默认仓库名：wxcj（可传 用户名/其他仓库名 覆盖）
rem
rem  用法：
rem    upload.bat                  交互输入 GitHub 用户名
rem    upload.bat 用户名            推到 用户名/wxcj
rem    upload.bat 用户名 -force     没有改动也强制触发一次构建
rem    upload.bat 用户名/仓库名     推到指定仓库
rem
rem  git 查找顺序：
rem    PATH -> 本工作区 _tools\MinGit -> Program Files -> LocalAppData -> E:\rec\tools\MinGit
rem ============================================================

set "REPO=%~1"
set "FORCE=%~2"
set "REPO_NAME=wxcj"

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

if /i "%FORCE%"=="-force" goto :empty_commit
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

git remote get-url origin >nul 2>nul
if errorlevel 1 goto :add_remote
git remote set-url origin https://github.com/%REPO%.git
goto :push

:add_remote
git remote add origin https://github.com/%REPO%.git

:push
for /f "delims=" %%b in ('git rev-parse --abbrev-ref HEAD 2^>nul') do set "BRANCH=%%b"
if "%BRANCH%"=="" set "BRANCH=main"

echo [*] 推送到 https://github.com/%REPO%.git （%BRANCH%）
git push -u origin %BRANCH%
if errorlevel 1 goto :push_fail

echo.
echo [+] 推送完成
echo     构建进度：https://github.com/%REPO%/actions
echo     下载 APK：对应的 run -^> Artifacts -^> WeChatAntiRecall-debug
echo.
pause
exit /b 0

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
echo     1) 还没登录 GitHub（首次推送会弹浏览器，登录后重跑）
echo     2) 仓库 %REPO% 不存在或没有写权限
echo     3) 默认分支不是 %BRANCH%
echo     4) 仓库里已有 README 等文件：先 git pull --rebase origin %BRANCH% 再重跑
echo.
pause
exit /b 1
