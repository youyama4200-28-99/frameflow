package jp.local.smbvideo.smb

actual fun platformMediaGateway(): RemoteMediaGateway = JcifsMediaGateway()

