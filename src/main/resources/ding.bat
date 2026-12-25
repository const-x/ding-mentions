@echo off
setlocal

cd /d "%~dp0"
start "" /b java -Xmx512m -Dfile.encoding=UTF-8 -Dconfig.dir=./ -XX:NativeMemoryTracking=summary -cp "./ding-mentions-jar-with-dependencies.jar" idv.const_x.dws.mentions.MentionMonitor %* >> "%~dp0error.log" 2>&1
echo MentionMonitor started in background.

endlocal
