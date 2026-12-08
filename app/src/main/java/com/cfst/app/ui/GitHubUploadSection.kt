package com.cfst.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cfst.app.upload.GitHubUploadSettings
import com.cfst.app.upload.GitHubUploader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun GitHubUploadSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved = remember { GitHubUploadSettings.load(context) }

    var enabled by remember { mutableStateOf(saved.enabled) }
    var repo by remember { mutableStateOf(saved.repo) }
    var branch by remember { mutableStateOf(saved.branch) }
    var directory by remember { mutableStateOf(saved.directory) }
    var token by remember { mutableStateOf(saved.token) }
    var status by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }

    fun current() = GitHubUploadSettings(enabled, repo, branch, directory, token)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "定时测速结果自动上传到 GitHub", fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = {
                enabled = it
                GitHubUploadSettings.save(context, current())
            })
        }

        run {
            OutlinedTextField(
                value = repo,
                onValueChange = { repo = it },
                label = { Text("仓库 (owner/repo)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = branch,
                onValueChange = { branch = it },
                label = { Text("分支") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = directory,
                onValueChange = { directory = it },
                label = { Text("目录") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("Fine-grained Token") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    GitHubUploadSettings.save(context, current())
                    status = "已保存"
                }) {
                    Text("保存", fontSize = 12.sp)
                }
                TextButton(
                    enabled = !checking,
                    onClick = {
                        GitHubUploadSettings.save(context, current())
                        checking = true
                        status = "检查中..."
                        scope.launch {
                            status = withContext(Dispatchers.IO) { GitHubUploader.checkRepo(current()) }
                            checking = false
                        }
                    }
                ) {
                    Text("保存并检查连接", fontSize = 12.sp)
                }
            }
            if (status.isNotEmpty()) {
                Text(
                    text = status,
                    fontSize = 12.sp,
                    color = if (status.startsWith("连接成功：")) Color(0xFF388E3C) else Color.Gray
                )
            }
            Text(
                text = "每次定时测速后自动写入 latest.json 和 history/年-月/ 下的历史文件。默认写入本项目的 results 分支。手动测速结果可在结果区或历史记录里点上传按钮自行选择上传（仓库和 Token 用这里的设置）。Token 只需该仓库的 Contents 读写权限，加密保存在本机。",
                fontSize = 11.sp,
                color = Color.Gray
            )
        }
    }
}
