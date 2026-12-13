package com.doodle.takip

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

data class ShareDraft(val subject: String, val body: String)

/** Gmail ile konum/rota paylaşım penceresi: alıcı, konu ve gövde düzenlenebilir. */
@Composable
fun ShareDialog(
    draft: ShareDraft,
    onDismiss: () -> Unit,
    onSend: (to: String, subject: String, body: String) -> Unit
) {
    var to by remember(draft) { mutableStateOf("") }
    var subject by remember(draft) { mutableStateOf(draft.subject) }
    var body by remember(draft) { mutableStateOf(draft.body) }
    var error by remember(draft) { mutableStateOf<String?>(null) }

    fun isValidEmail(s: String): Boolean {
        val v = s.trim()
        if (v.isEmpty()) return true // boş bırakılırsa Gmail'de doldurulur
        val at = v.indexOf('@')
        return at > 0 && v.indexOf('.', at) > at + 1 && !v.contains(' ')
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
                .border(2.dp, Ui.Ink, RoundedCornerShape(20.dp))
                .verticalScroll(rememberScrollState())
                .padding(18.dp)
        ) {
            Text("✉ Gmail ile Paylaş", fontSize = 20.sp, fontWeight = FontWeight.Black, color = Ui.Ink)
            Spacer(Modifier.height(4.dp))
            Text(
                "Konum bilgisi ve harita bağlantıları hazır. Alıcıyı yazın, Gmail'e gönderin.",
                fontSize = 13.sp, color = Color(0xFF6B6257)
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = to,
                onValueChange = { to = it; error = null },
                label = { Text("Alıcı e-posta") },
                placeholder = { Text("ornek@eposta.com") },
                supportingText = {
                    Text(
                        error ?: "Boş bırakırsanız Gmail açıldığında kendiniz doldurursunuz.",
                        color = if (error != null) Ui.Coral else Color(0xFF8A7F6B),
                        fontSize = 11.sp
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = subject,
                onValueChange = { subject = it },
                label = { Text("Konu") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text("Mesaj") },
                minLines = 4,
                maxLines = 7,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SketchButton("Vazgeç", Color.White, modifier = Modifier.weight(1f), fontSize = 15) { onDismiss() }
                SketchButton("✉ Gmail'e Gönder", Ui.Green, modifier = Modifier.weight(1.35f), fontSize = 15) {
                    if (!isValidEmail(to)) {
                        error = "Geçerli bir e-posta adresi girin (örn: ornek@eposta.com)"
                    } else {
                        onSend(to.trim(), subject, body)
                        onDismiss()
                    }
                }
            }
        }
    }
}
