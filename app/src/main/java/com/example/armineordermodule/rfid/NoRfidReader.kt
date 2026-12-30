package com.example.armineordermodule.rfid

/**
 * RFID donanimi olmayan terminaller (Zebra TC21/TC22) icin bos surucu. Hicbir donanima ve
 * SDK'ya dokunmaz; bir RFID ekrani yanlislikla acilsa bile uygulama cokmez, sadece "bagli
 * degil" gorunur.
 */
internal object NoRfidReader : RfidReader {
    override val type = RfidReaderType.NONE
    override val isConnected = false
    override val triggerSource = TriggerSource.READER
    override val isHoldToReadOnly = false

    override fun connect(): ConnectResult = ConnectResult.Failure("Bu cihazda RFID okuyucu yok")
    override fun disconnect() = Unit
    override fun startInventory(listener: RfidTagListener) = false
    override fun stopInventory() = Unit
    override fun isTriggerKey(keyCode: Int) = false
    override fun setTriggerListener(listener: RfidTriggerListener?) = Unit
}
