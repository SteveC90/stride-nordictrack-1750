# Generate STRIDE's spoken clips.
#
# The console has no text-to-speech engine, so every sentence it says is a
# recording shipped in the APK (see CoachVoice.kt). This script makes them:
# Windows' own speech synthesiser writes a WAV per phrase, and ffmpeg packs it
# down to a small mono Ogg Vorbis file in the app's res/raw.
#
# Run with Windows PowerShell (not pwsh 7, which has no System.Speech):
#
#     powershell.exe -ExecutionPolicy Bypass -File stride\voice\make-voice.ps1
#
# Needs ffmpeg on PATH. The clips are committed, so this only has to be run
# again when a phrase is added or changed here. To use a different voice,
# pass -Voice "Microsoft Zira Desktop" (or any installed one), or replace any
# .ogg with a recording of the same name.
param(
    [string]$Voice = "",
    [int]$Rate = 1
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Speech

$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$out  = Join-Path $here "..\app\console\stride\app\src\main\res\raw"
$tmp  = Join-Path $env:TEMP "stride-voice"
New-Item -ItemType Directory -Force -Path $out, $tmp | Out-Null

# name -> what is said. Names are Android resource names: a-z, 0-9, underscore.
$clips = [ordered]@{
    # --- the coach: one spoken line per kind of moment (Coach.kt) -------------
    # Where the ribbon shows a fixed sentence (Coach.fallback) the clip says the
    # same words; where it shows figures, the clip is the short version of it.
    "c_opening"      = "Right, let's get into it. Settle in and warm those legs."
    "c_warmup_done"  = "Warm-up done. Settle into a pace that feels easy."
    "c_cooldown"     = "Easing down now. Good work."
    "c_resumed"      = "Back on it."
    "c_segment_up"   = "Hill coming up."
    "c_segment_down" = "Downhill coming up."
    "c_segment_flat" = "Levelling out soon."
    "c_pace_drop"    = "Pace has eased off a little."
    "c_steady"       = "Nice rhythm. That pace is holding well."
    "c_hr_climb"     = "Effort is up. Breathe into it and keep the rhythm."
    "c_hr_settled"   = "Heart rate is back down. Nicely recovered."
    "c_zone_low"     = "Heart rate is low. A touch more pace, if you have it."
    "c_zone_high"    = "Heart rate is high. Long stride, long breaths."
    "c_checkin"      = "Still going. Keep it up."
    "c_summary"      = "Workout complete. Nice work."

    # --- a training run (MainActivity.trainingTick, Training.cueClips) ---
    "t_faster"    = "Speeding up."
    "t_slower"    = "Slowing down."
    "t_warm_up"   = "Warm up."
    "t_jog"       = "Easy jog."
    "t_cool_down" = "Cool down. Walk it out."
    "t_run"       = "Run."
    "t_walk"      = "Walk."
    "t_easy"      = "Easy pace."
    "t_long"      = "Long run. Keep it easy."
    "t_tempo"     = "Tempo. Comfortably hard."
    "t_fast"      = "Fast."
    "t_recover"   = "Recover."
    "t_race"      = "Race pace."
    "t_stride"    = "Stride."
    "t_last"      = "Last one."
    "t_done"      = "Run complete. Nice work."
    "t_plan_done" = "Plan complete. You are ready to race."

    # --- distance marks (Coach.KM_CLIPS, Coach.MI_CLIPS) -----------------------
    "m_half_km" = "Five hundred metres."
    "m_half_mi" = "Half a mile."
    "km_1"      = "One kilometre."
    "mi_1"      = "One mile."
}
2..42 | ForEach-Object { $clips["km_$_"] = "$_ kilometres." }
2..26 | ForEach-Object { $clips["mi_$_"] = "$_ miles." }

$synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
if ($Voice) { $synth.SelectVoice($Voice) }
$synth.Rate = $Rate
Write-Host "voice: $($synth.Voice.Name), $($clips.Count) clips -> $out"

foreach ($name in $clips.Keys) {
    $wav = Join-Path $tmp "$name.wav"
    $ogg = Join-Path $out "$name.ogg"
    $synth.SetOutputToWaveFile($wav)
    $synth.Speak($clips[$name])
    $synth.SetOutputToNull()
    # Mono, 22 kHz, leading and trailing silence trimmed so two clips said one
    # after the other do not have a gap between them, and a touch louder: the
    # synthesiser's level is low next to a film's soundtrack.
    & ffmpeg -y -loglevel error -i $wav `
        -af "silenceremove=start_periods=1:start_threshold=-50dB,areverse,silenceremove=start_periods=1:start_threshold=-50dB,areverse,volume=1.6,alimiter=limit=0.95,apad=pad_dur=0.12" `
        -ac 1 -ar 22050 -c:a libvorbis -q:a 3 $ogg
    if ($LASTEXITCODE -ne 0) { throw "ffmpeg failed on $name" }
}
$synth.Dispose()
Remove-Item -Recurse -Force $tmp
Write-Host "done"
