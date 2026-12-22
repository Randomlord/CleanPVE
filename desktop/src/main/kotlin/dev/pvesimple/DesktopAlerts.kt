package dev.pvesimple

import java.awt.Color
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.image.BufferedImage
import java.util.concurrent.TimeUnit

internal object DesktopAlerts {
    @Volatile
    private var trayIcon: TrayIcon? = null

    @Volatile
    private var trayAttempted = false

    fun installTray() {
        if (trayAttempted) return
        trayAttempted = true
        trayIcon = runCatching { attachTray() }.getOrNull()
    }

    fun notify(title: String, body: String) {
        val posted = runCatching { postTray(title, body) }.getOrDefault(false) ||
            runCatching { postLinuxNotification(title, body) }.getOrDefault(false)
        if (!posted) {
            runCatching { System.err.println("CleanPVE: $title — $body") }
        }
    }

    private fun attachTray(): TrayIcon? {
        if (GraphicsEnvironment.isHeadless()) return null
        if (!SystemTray.isSupported()) return null
        val icon = TrayIcon(trayImage(), "CleanPVE")
        icon.isImageAutoSize = true
        SystemTray.getSystemTray().add(icon)
        return icon
    }

    private fun postTray(title: String, body: String): Boolean {
        val icon = trayIcon ?: return false
        icon.displayMessage(title, body, TrayIcon.MessageType.WARNING)
        return true
    }

    private fun postLinuxNotification(title: String, body: String): Boolean {
        if (!isLinux()) return false
        val process = ProcessBuilder(
            "notify-send",
            "--app-name=CleanPVE",
            "--",
            title,
            body,
        ).redirectErrorStream(true).start()
        val finished = process.waitFor(2, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            return false
        }
        return process.exitValue() == 0
    }

    private fun isLinux(): Boolean =
        System.getProperty("os.name").orEmpty().contains("linux", ignoreCase = true)

    private fun trayImage(): BufferedImage {
        val size = 32
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0x0A0A0A)
        g.fillRoundRect(0, 0, size, size, 8, 8)
        g.color = Color(0xF4F4F5)
        g.stroke = java.awt.BasicStroke(2f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
        g.draw(Line2D.Double(16.0, 8.0, 8.0, 23.0))
        g.draw(Line2D.Double(16.0, 8.0, 24.0, 23.0))
        g.draw(Line2D.Double(8.0, 23.0, 24.0, 23.0))
        fillNode(g, 16.0, 8.0, 2.4)
        fillNode(g, 8.0, 23.0, 2.4)
        fillNode(g, 24.0, 23.0, 2.4)
        g.dispose()
        return image
    }

    private fun fillNode(g: Graphics2D, x: Double, y: Double, r: Double) {
        g.fill(Ellipse2D.Double(x - r, y - r, r * 2, r * 2))
    }
}
