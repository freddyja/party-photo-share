package com.freddyja.partyphotoshare.util

import java.text.NumberFormat

fun photoCountLabel(count: Int): String =
    if (count == 1) "1 photo" else NumberFormat.getIntegerInstance().format(count) + " photos"
