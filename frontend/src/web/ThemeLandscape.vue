<script setup lang="ts">
defineProps<{ centered?: boolean }>();
</script>

<template>
  <svg viewBox="0 0 1080 232" :preserveAspectRatio="centered ? 'xMidYMax slice' : 'xMaxYMid slice'" aria-hidden="true">
    <defs>
      <linearGradient id="sky" x2="0" y2="1">
        <stop stop-color="currentColor" stop-opacity=".32"/>
        <stop offset=".65" stop-color="white" stop-opacity=".25"/>
      </linearGradient>
      <linearGradient id="mist" x2="0" y2="1">
        <stop stop-color="currentColor"/>
        <stop offset="1" stop-color="var(--theme-tint)"/>
      </linearGradient>
      <linearGradient id="water" x2="0" y2="1">
        <stop stop-color="white" stop-opacity=".52"/>
        <stop offset="1" stop-color="currentColor" stop-opacity=".38"/>
      </linearGradient>
      <linearGradient id="veil">
        <stop stop-color="var(--theme-bubble)"/>
        <stop offset=".22" stop-color="var(--theme-bubble)" stop-opacity=".94"/>
        <stop offset=".63" stop-color="var(--theme-bubble)" stop-opacity="0"/>
      </linearGradient>
      <radialGradient id="light">
        <stop stop-color="#fffdf3"/>
        <stop offset="1" stop-color="#fffdf3" stop-opacity="0"/>
      </radialGradient>
      <path id="bird" d="M0 0q6 0 10 5Q14 0 22 -1q-7 2 -12 8Q5 2 0 0" />
      <path id="fir" d="M0 0l-3 12 1.7-.8-3 8 2-.8-3.4 8.2 4.9-1V30H.8v-5l5 1.6-3.7-8.2 2.1.8-3-8L3 12Z"/>
      <g id="grove">
        <use href="#fir" transform="translate(0 5) scale(.7)"/>
        <use href="#fir" transform="translate(5 1) scale(.9)"/>
        <use href="#fir" transform="translate(10 10) scale(.6)"/>
        <use href="#fir" transform="translate(16 -8) scale(1.25)"/>
        <use href="#fir" transform="translate(22 2) scale(.86)"/>
        <use href="#fir" transform="translate(27 -1)"/>
      </g>
    </defs>
    <rect width="1080" height="232" fill="url(#sky)"/>
    <circle cx="832" cy="92" r="166" fill="url(#light)"/>
    <circle cx="832" cy="92" r="39" fill="#fffef8"/>
    <g fill="currentColor">
      <g opacity=".8">
        <use href="#bird" transform="translate(683 49) rotate(-14) scale(.85)"/>
        <use href="#bird" transform="translate(724 37) rotate(8) scale(.56)"/>
        <use href="#bird" transform="translate(709 66) rotate(5) scale(.46)"/>
      </g>
      <path opacity=".17" d="M0 130L252 70 316 103 371 86 419 125 520 80 559 94 646 71 705 110 740 101 804 130 867 99 883 104 943 62 966 77 997 67 1080 92V174H0Z"/>
      <path opacity=".5" fill="url(#mist)" d="M0 153L331 117 375 127 448 93 469 99 517 81 561 116 605 100 622 110 655 102 718 129 737 127 778 141 841 121 863 123 918 89 936 94 953 82 984 85 1080 50V177H0Z"/>
      <path opacity=".45" fill="url(#mist)" d="M0 165L486 117 503 118 557 101 595 122 617 123 639 137 680 136 741 153 764 145 814 155 886 120 914 116 977 79 991 84 1030 54 1080 43V179H0Z"/>
      <path opacity=".5" d="M706 173Q749 169 796 151T896 137L954 120 981 113 1010 88 1080 68V173Z"/>
      <path opacity=".6" d="M0 92Q422 104 480 132T604 156Q675 159 731 176H0Z"/>
      <path d="M0 173H1080V232H0Z" fill="url(#water)"/>
      <path d="M720 177h184m-217 5h113m20 3h62m-93 5h52m-136 12h106m-56 9h62m-7-17h78m-35 15h34m-74 11h50" fill="none" stroke="white" opacity=".6"/>
      <g opacity=".84">
        <path d="M1080 88L1040 119 1017 123 1007 133 966 146 950 156 919 161 897 171 850 177 1080 182Z"/>
        <use v-for="n in 9" :key="n" href="#grove" :transform="'translate(' + (908+n*20) + ' ' + (169-n*8) + ') scale(.75)'"/>
      </g>
      <g :transform="centered ? 'translate(-312 0)' : undefined">
        <path d="M0 85L380 107Q435 122 487 161L570 174 632 186 673 193 0 202Z"/>
        <path d="M0 90L398 115 435 132 489 146 546 170 600 187 635 203 677 208 750 232H0Z" fill="var(--theme-hover)"/>
        <g fill="var(--theme-hover)">
          <use v-for="n in 9" :key="n" href="#grove" :transform="'translate(' + (380+n*23) + ' ' + (93+n*9) + ') scale(' + (1.6-n*.09) + ')'"/>
        </g>
      </g>
      <g fill="var(--theme-hover)">
        <path d="M1080 121L1036 146 1001 155 972 172 923 184 880 201 801 232H1080Z"/>
        <use v-for="n in 8" :key="n" href="#grove" :transform="'translate(' + (865+n*26) + ' ' + (196-n*11) + ') scale(' + (.45+n*.16) + ')'"/>
      </g>
    </g>
    <rect v-if="!centered" width="1080" height="232" fill="url(#veil)"/>
  </svg>
</template>
